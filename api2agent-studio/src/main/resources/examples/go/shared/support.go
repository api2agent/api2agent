package main

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"io"
	"log"
	"mime"
	"net"
	"net/http"
	"net/netip"
	"net/url"
	"os"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"
)

const jsonMedia = "application/json"
const limit = 65536
const safeInteger = 9007199254740991

type parameterRule struct {
	Type    string
	Minimum string
	Maximum string
}

var rules = settings[map[string]parameterRule](@@RULES_TEXT@@)
var outputs = settings[map[string]any](@@OUTPUTS_TEXT@@)
var rejected = errors.New("invalid request or upstream response")
var safeSegment = regexp.MustCompile(`^[A-Za-z0-9._~-]{1,128}$`)
var unsafeMapKey = regexp.MustCompile(`(?i:authorization|credential|passcode|password|secret|token|cookie|api.?key|private.?key)|^(?:__proto__|constructor|prototype)$`)
var apiKeyPattern = regexp.MustCompile(`^[!-~]+$`)
var dnsHost = regexp.MustCompile(`(?i)^[a-z0-9][a-z0-9.-]*\.[a-z][a-z0-9-]*$`)
var originDNSHost = regexp.MustCompile(`^(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\.)+[A-Za-z](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?$`)

func settings[T any](text string) T {
	var values T
	decoder := json.NewDecoder(strings.NewReader(text))
	decoder.UseNumber()
	if decoder.Decode(&values) != nil {
		log.Fatal("Invalid generated operation settings.")
	}
	return values
}

func bounded(input io.Reader) ([]byte, error) {
	body, err := io.ReadAll(io.LimitReader(input, limit+1))
	if err != nil || len(body) > limit || !utf8.Valid(body) || !json.Valid(body) {
		return nil, rejected
	}
	return body, nil
}

func pathValue(value any, rule parameterRule) (string, error) {
	switch rule.Type {
	case "string":
		text, ok := value.(string)
		if ok && text != "." && text != ".." && safeSegment.MatchString(text) {
			return text, nil
		}
	case "":
		number, err := integer(value)
		minimum, minErr := strconv.ParseInt(rule.Minimum, 10, 64)
		maximum, maxErr := strconv.ParseInt(rule.Maximum, 10, 64)
		if err == nil && minErr == nil && maxErr == nil && number >= minimum && number <= maximum {
			return strconv.FormatInt(number, 10), nil
		}
	}
	return "", rejected
}

func integer(value any) (int64, error) {
	text, quoted := value.(string)
	if !quoted {
		number, ok := value.(json.Number)
		if !ok {
			return 0, rejected
		}
		text = number.String()
	}
	n, err := strconv.ParseInt(text, 10, 64)
	if err != nil || (strconv.FormatInt(n, 10) != text && text != "-0") || !quoted && (n < -safeInteger || n > safeInteger) {
		return 0, rejected
	}
	return n, nil
}

func project(response *http.Response) (any, error) {
	status := response.StatusCode
	rule, ok := outputs[strconv.Itoa(status)]
	if !ok || status < 200 || status >= 300 {
		return nil, rejected
	}
	fields, _ := rule.(map[string]any)
	integerMap := rule == "int32-map"
	allowBody := rule == "undeclared" && isLoopbackHTTP(response.Request.URL) &&
		os.Getenv("AGENT_ALLOW_UNDECLARED_RESPONSE") == "true"
	if len(fields) == 0 && !integerMap && !allowBody {
		return map[string]int{"httpStatus": status}, nil
	}
	media, _, err := mime.ParseMediaType(response.Header.Get("Content-Type"))
	if err != nil || media != jsonMedia || len(response.Header.Values("Content-Type")) != 1 || response.Header.Get("Content-Encoding") != "" {
		return nil, rejected
	}
	body, err := bounded(response.Body)
	if err != nil {
		return nil, err
	}
	if allowBody {
		return json.RawMessage(body), nil
	}
	decoder := json.NewDecoder(bytes.NewReader(body))
	decoder.UseNumber()
	if itemFields, array := fields["$array"].(map[string]any); array {
		var items []map[string]any
		if decoder.Decode(&items) != nil || items == nil {
			return nil, rejected
		}
		projected := make([]map[string]any, 0, len(items))
		for _, item := range items {
			if item == nil {
				return nil, rejected
			}
			projected = append(projected, projectFields(item, itemFields))
		}
		return projected, nil
	}
	var data map[string]any
	if decoder.Decode(&data) != nil || data == nil {
		return nil, rejected
	}
	if integerMap {
		return projectIntegerMap(data), nil
	}
	return projectFields(data, fields), nil
}

func projectFields(data, fields map[string]any) map[string]any {
	result := map[string]any{}
	for field, kind := range fields {
		if value, exists := data[field]; exists && matches(value, kind) {
			result[field] = value
		}
	}
	return result
}

func projectIntegerMap(entries map[string]any) map[string]int32 {
	result := map[string]int32{}
	for key, value := range entries {
		number, ok := value.(json.Number)
		if !ok || !safeSegment.MatchString(key) || unsafeMapKey.MatchString(key) {
			continue
		}
		if parsed, err := strconv.ParseInt(number.String(), 10, 32); err == nil {
			result[key] = int32(parsed)
		}
	}
	return result
}

func matches(value, kind any) bool {
	switch v := value.(type) {
	case string:
		return kind == "string"
	case bool:
		return kind == "boolean"
	case nil:
		return kind == "null"
	case json.Number:
		if kind == "integer" {
			_, err := integer(v)
			return err == nil
		}
		_, err := v.Float64()
		return kind == "number" && err == nil
	}
	return false
}

func upstreamOrigin() *url.URL {
	configured := server
	if configured == "" {
		configured = strings.TrimSpace(os.Getenv("AGENT_UPSTREAM_ORIGIN"))
	}
	origin, err := url.Parse(configured)
	if server == "" && (err != nil || !validOriginSetting(configured, origin)) {
		log.Fatal("Set AGENT_UPSTREAM_ORIGIN to an HTTP or HTTPS origin with only the host and optional port.")
	}
	if err != nil || origin.User != nil {
		log.Fatal("Invalid generated read.")
	}
	return origin
}

func validOriginSetting(configured string, origin *url.URL) bool {
	if origin.Scheme != "http" && origin.Scheme != "https" {
		return false
	}
	host := origin.Hostname()
	if !isLoopbackHTTP(origin) && (len(host) > 253 || !originDNSHost.MatchString(host)) {
		return false
	}
	authority := host
	if portText := origin.Port(); portText != "" {
		port, err := strconv.Atoi(portText)
		if err != nil || port < 1 || port > 65535 {
			return false
		}
		authority += ":" + strconv.Itoa(port)
	}
	return strings.TrimSuffix(configured, "/") == origin.Scheme+"://"+authority
}

func upstreamClient(origin *url.URL) *http.Client {
	if !slices.Contains([]string{"GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"}, method) {
		log.Fatal("Invalid generated HTTP method.")
	}
	peer := "127.0.0.1"
	if !isLoopbackHTTP(origin) {
		if !dnsHost.MatchString(origin.Hostname()) ||
			(origin.Scheme != "https" && (origin.Scheme != "http" || os.Getenv("AGENT_ALLOW_REMOTE_HTTP") != "true")) {
			log.Fatal("Use loopback HTTP, pinned HTTPS, or pinned public HTTP with AGENT_ALLOW_REMOTE_HTTP=true.")
		}
		configured := os.Getenv("AGENT_UPSTREAM_PEERS")
		for i, item := range strings.Split(configured, ",") {
			ip, err := netip.ParseAddr(strings.TrimSpace(item))
			if len(configured) > 256 || err != nil || !publicPeer(ip) {
				log.Fatal("Set AGENT_UPSTREAM_PEERS to approved public IPv4 addresses.")
			}
			if i == 0 {
				peer = ip.String()
			}
		}
	}
	dial := func(ctx context.Context, network, addr string) (net.Conn, error) {
		host, port, err := net.SplitHostPort(addr)
		if err != nil || !strings.EqualFold(host, origin.Hostname()) {
			return nil, rejected
		}
		dialer := net.Dialer{Timeout: 3 * time.Second}
		return dialer.DialContext(ctx, "tcp4", net.JoinHostPort(peer, port))
	}
	return &http.Client{
		Timeout:       5 * time.Second,
		Transport:     &http.Transport{DialContext: dial, DisableCompression: true, DisableKeepAlives: true, MaxResponseHeaderBytes: limit},
		CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
	}
}

func isLoopbackHTTP(origin *url.URL) bool {
	host := strings.ToLower(origin.Hostname())
	return origin.Scheme == "http" && (host == "localhost" || host == "127.0.0.1")
}

func publicPeer(ip netip.Addr) bool {
	if !ip.Is4() || !ip.IsGlobalUnicast() || ip.IsPrivate() {
		return false
	}
	for _, block := range []string{"0.0.0.0/8", "100.64.0.0/10", "168.63.129.16/32", "192.0.0.0/24",
		"192.0.2.0/24", "192.88.99.0/24", "198.18.0.0/15", "198.51.100.0/24", "203.0.113.0/24", "240.0.0.0/4"} {
		if netip.MustParsePrefix(block).Contains(ip) {
			return false
		}
	}
	return true
}

func invoke(ctx context.Context, client *http.Client, origin string, outbound outboundRequest, headers http.Header) (any, error) {
	request, err := outbound.create(method, origin, headers)
	if err != nil {
		return nil, err
	}
	response, err := client.Do(request.WithContext(ctx))
	if err != nil {
		return nil, err
	}
	defer response.Body.Close()
	return project(response)
}
