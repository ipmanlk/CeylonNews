package fetcher

import (
	"context"
	"fmt"
	"net"
	"net/url"
	"strings"
)

// guardDialContext returns a dial function that refuses a connection to a
// non-public address. Article URLs come from feeds and pages, so without this a
// hostile source could make the server reach loopback, link-local or private
// services. The check runs on every dial, including redirects, and the socket is
// opened against the address that was checked so a name cannot resolve to a
// public address for the check and a private one for the connection.
func guardDialContext(dialer *net.Dialer, allowPrivate bool) func(ctx context.Context, network, address string) (net.Conn, error) {
	return func(ctx context.Context, network, address string) (net.Conn, error) {
		host, port, err := net.SplitHostPort(address)
		if err != nil {
			return nil, err
		}
		if allowPrivate {
			return dialer.DialContext(ctx, network, address)
		}

		addresses, err := resolvePublicHost(ctx, host)
		if err != nil {
			return nil, err
		}

		var lastErr error
		for _, ip := range addresses {
			conn, err := dialer.DialContext(ctx, network, net.JoinHostPort(ip.String(), port))
			if err != nil {
				lastErr = err
				continue
			}
			return conn, nil
		}
		return nil, lastErr
	}
}

// checkPublicURL accepts only an http(s) URL whose host resolves to a public
// address. It is used before a fetch that goes through another transport, which
// cannot enforce the dial-time guard.
func checkPublicURL(ctx context.Context, rawURL string, allowPrivate bool) error {
	if allowPrivate {
		return nil
	}

	parsed, err := url.Parse(rawURL)
	if err != nil {
		return fmt.Errorf("invalid url %q: %w", rawURL, err)
	}
	scheme := strings.ToLower(parsed.Scheme)
	if scheme != "http" && scheme != "https" {
		return fmt.Errorf("refusing to fetch %q: unsupported scheme", rawURL)
	}
	return checkPublicHost(ctx, parsed.Hostname())
}

// checkPublicHost rejects a host that resolves to any non-public address.
func checkPublicHost(ctx context.Context, host string) error {
	_, err := resolvePublicHost(ctx, host)
	return err
}

// resolvePublicHost resolves a host and returns its addresses, erroring when any
// of them is non-public. A literal address is returned without a lookup.
func resolvePublicHost(ctx context.Context, host string) ([]net.IP, error) {
	if host == "" {
		return nil, fmt.Errorf("refusing to connect to an empty host")
	}

	if ip := net.ParseIP(host); ip != nil {
		if isPublicIP(ip) {
			return []net.IP{ip}, nil
		}
		return nil, fmt.Errorf("refusing to connect to non-public address %s", host)
	}

	addresses, err := net.DefaultResolver.LookupIPAddr(ctx, host)
	if err != nil {
		return nil, err
	}
	ips := make([]net.IP, 0, len(addresses))
	for _, address := range addresses {
		if !isPublicIP(address.IP) {
			return nil, fmt.Errorf("refusing to connect to %s, which resolves to non-public address %s", host, address.IP)
		}
		ips = append(ips, address.IP)
	}
	if len(ips) == 0 {
		return nil, fmt.Errorf("refusing to connect to %s, which did not resolve", host)
	}
	return ips, nil
}

// isPublicIP reports whether an address is routable on the public internet.
func isPublicIP(ip net.IP) bool {
	if ip.IsLoopback() || ip.IsLinkLocalUnicast() || ip.IsLinkLocalMulticast() ||
		ip.IsMulticast() || ip.IsUnspecified() || ip.IsPrivate() {
		return false
	}
	return true
}
