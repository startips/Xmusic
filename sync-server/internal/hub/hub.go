package hub

import (
	"context"
	"encoding/json"
	"sync"
	"sync/atomic"
	"time"

	"github.com/coder/websocket"
)

type Event struct {
	Type      string `json:"type"`
	Module    string `json:"module,omitempty"`
	Revision  int64  `json:"revision,omitempty"`
	ByDevice  string `json:"byDevice,omitempty"`
	UpdatedAt int64  `json:"updatedAt,omitempty"`
}

type clientConn struct {
	deviceID string
	conn     *websocket.Conn
	send     chan []byte
	cancel   context.CancelFunc
	revoked  atomic.Bool
}

type Hub struct {
	mu      sync.RWMutex
	clients map[string]map[*clientConn]struct{}
}

func New() *Hub {
	return &Hub{
		clients: make(map[string]map[*clientConn]struct{}),
	}
}

func (h *Hub) ServeConn(parentCtx context.Context, deviceID string, conn *websocket.Conn) {
	ctx, cancel := context.WithCancel(parentCtx)
	c := &clientConn{
		deviceID: deviceID,
		conn:     conn,
		send:     make(chan []byte, 32),
		cancel:   cancel,
	}
	h.add(c)
	defer func() {
		h.remove(c)
		cancel()
		if !c.revoked.Load() {
			_ = conn.Close(websocket.StatusNormalClosure, "bye")
		}
	}()

	// Writer + 30s heartbeat ping goroutine (keeps Cloudflare Tunnel WS alive under 100s idle limit).
	go func() {
		ticker := time.NewTicker(30 * time.Second)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case msg, ok := <-c.send:
				if !ok {
					return
				}
				wCtx, wCancel := context.WithTimeout(ctx, 10*time.Second)
				err := conn.Write(wCtx, websocket.MessageText, msg)
				wCancel()
				if err != nil {
					cancel()
					return
				}
			case <-ticker.C:
				pCtx, pCancel := context.WithTimeout(ctx, 10*time.Second)
				err := conn.Ping(pCtx)
				pCancel()
				if err != nil {
					cancel()
					return
				}
			}
		}
	}()

	// Reader loop: rely on the 30s Ping/Pong goroutine above for dead-peer detection
	// rather than a per-read timeout (coder/websocket handles control frames internally).
	for {
		_, data, err := conn.Read(ctx)
		if err != nil {
			return
		}
		if string(data) == "ping" {
			select {
			case c.send <- []byte(`{"type":"pong"}`):
			default:
			}
		}
	}
}

func (h *Hub) BroadcastModuleUpdated(module string, revision int64, byDevice string, updatedAt int64, includeSender bool) {
	raw, err := json.Marshal(Event{
		Type:      "module_updated",
		Module:    module,
		Revision:  revision,
		ByDevice:  byDevice,
		UpdatedAt: updatedAt,
	})
	if err != nil {
		return
	}
	h.mu.RLock()
	defer h.mu.RUnlock()
	for devID, set := range h.clients {
		if !includeSender && devID == byDevice {
			continue
		}
		for c := range set {
			select {
			case c.send <- raw:
			default:
			}
		}
	}
}

func (h *Hub) DisconnectDevice(deviceID string) {
	h.mu.RLock()
	set := h.clients[deviceID]
	conns := make([]*clientConn, 0, len(set))
	for c := range set {
		conns = append(conns, c)
	}
	h.mu.RUnlock()
	for _, c := range conns {
		c.revoked.Store(true)
		go func(cc *clientConn) {
			_ = cc.conn.Close(websocket.StatusPolicyViolation, "device revoked")
			cc.cancel()
		}(c)
	}
}

func (h *Hub) IsOnline(deviceID string) bool {
	h.mu.RLock()
	defer h.mu.RUnlock()
	return len(h.clients[deviceID]) > 0
}

func (h *Hub) OnlineDeviceCount() int {
	h.mu.RLock()
	defer h.mu.RUnlock()
	return len(h.clients)
}

func (h *Hub) add(c *clientConn) {
	h.mu.Lock()
	defer h.mu.Unlock()
	set, ok := h.clients[c.deviceID]
	if !ok {
		set = make(map[*clientConn]struct{})
		h.clients[c.deviceID] = set
	}
	set[c] = struct{}{}
}

func (h *Hub) remove(c *clientConn) {
	h.mu.Lock()
	defer h.mu.Unlock()
	if set, ok := h.clients[c.deviceID]; ok {
		delete(set, c)
		if len(set) == 0 {
			delete(h.clients, c.deviceID)
		}
	}
}
