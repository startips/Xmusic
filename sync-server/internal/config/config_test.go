package config

import "testing"

func TestParseTrustedProxies(t *testing.T) {
	prefixes, err := ParseTrustedProxies("127.0.0.1, 172.16.0.0/12, ::1, ::ffff:10.0.0.5")
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if len(prefixes) != 4 {
		t.Fatalf("expected 4 prefixes, got %d", len(prefixes))
	}
	if prefixes[0].String() != "127.0.0.1/32" {
		t.Fatalf("expected 127.0.0.1/32, got %s", prefixes[0])
	}
	if prefixes[3].String() != "10.0.0.5/32" {
		t.Fatalf("expected unmapped 10.0.0.5/32, got %s", prefixes[3])
	}

	if empty, err := ParseTrustedProxies("   "); err != nil || len(empty) != 0 {
		t.Fatalf("expected empty list with nil err, got %v %v", empty, err)
	}
	if _, err := ParseTrustedProxies("not-a-cidr"); err == nil {
		t.Fatalf("expected error on invalid proxy")
	}
	if _, err := ParseTrustedProxies("10.0.0.1/99"); err == nil {
		t.Fatalf("expected error on invalid CIDR prefix length")
	}
}
