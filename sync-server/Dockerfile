FROM golang:1.24-alpine AS builder

WORKDIR /src
COPY go.mod go.sum* ./
RUN go mod download

COPY . .
RUN CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o /out/xmusic-sync-server ./cmd/server

FROM alpine:3.21

RUN apk add --no-cache ca-certificates tzdata wget \
  && addgroup -g 1000 -S xmusic && adduser -u 1000 -S -G xmusic xmusic \
  && mkdir -p /data && chown -R xmusic:xmusic /data

COPY --from=builder /out/xmusic-sync-server /usr/local/bin/xmusic-sync-server

USER xmusic
WORKDIR /data

ENV SYNC_LISTEN_ADDR=0.0.0.0:8787 \
    SYNC_DATA_DIR=/data

EXPOSE 8787

HEALTHCHECK --interval=30s --timeout=3s --start-period=5s --retries=3 \
  CMD wget -qO- http://127.0.0.1:8787/health >/dev/null 2>&1 || exit 1

ENTRYPOINT ["/usr/local/bin/xmusic-sync-server"]
