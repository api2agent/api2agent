package main

import (
	"bytes"
	"context"
	"crypto/subtle"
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

	"github.com/a2aproject/a2a-go/v2/a2a"
)

const address = "127.0.0.1:8080"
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
var accessTokenPattern = regexp.MustCompile(`^[A-Za-z0-9._~+/-]{32,256}$`)
var dnsHost = regexp.MustCompile(`(?i)^[a-z0-9][a-z0-9.-]*\.[a-z][a-z0-9-]*$`)
var originDNSHost = regexp.MustCompile(`^(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\.)+[A-Za-z](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?$`)

func settings[T any](text string) T {
	var values T
	if json.Unmarshal([]byte(text), &values) != nil {
		log.Fatal("Invalid generated operation settings.")
	}
	return values
}

func serve(title string, skill a2a.AgentSkill) {
	origin := upstreamOrigin()
	apiKey, authorization := protectedSettings(origin)
	client := upstreamClient(origin)
	base := strings.TrimSuffix(origin.String(), "/")
	card := a2a.AgentCard{
		Name: title, Description: skill.Description, Version: "1.0.0",
		SupportedInterfaces: []*a2a.AgentInterface{a2a.NewAgentInterface("http://"+address, a2a.TransportProtocolHTTPJSON)},
		DefaultInputModes: []string{jsonMedia}, DefaultOutputModes: []string{jsonMedia},
		Skills: []a2a.AgentSkill{skill},
	}
	handler := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", jsonMedia)
		fail := func(code int, status, message string) {
			w.WriteHeader(code)
			json.NewEncoder(w).Encode(map[string]any{"error": map[string]any{"code": code, "status": status, "message": message}})
		}
		if r.Host != address || len(r.Header.Values("Origin")) != 0 || r.URL.IsAbs() {
			fail(403, "PERMISSION_DENIED", "Use the local agent address.")
			return
		}
		if authorization != "" {
			values := r.Header.Values("Authorization")
			if len(values) != 1 || subtle.ConstantTimeCompare([]byte(values[0]), []byte(authorization)) != 1 {
				w.Header().Set("WWW-Authenticate", "Bearer")
				fail(401, "UNAUTHENTICATED", "Supply the agent access token.")
				return
			}
		}
		if r.Method == "GET" && r.RequestURI == "/.well-known/agent-card.json" {
			json.NewEncoder(w).Encode(card)
			return
		}
		if r.Method != "POST" || r.RequestURI != "/message:send" {
			fail(404, "NOT_FOUND", "Unknown route.")
			return
		}
		media, _, err := mime.ParseMediaType(r.Header.Get("Content-Type"))
		if err != nil || len(r.Header.Values("Content-Type")) != 1 || (media != jsonMedia && media != "application/a2a+json") {
			fail(415, "INVALID_ARGUMENT", "Send JSON.")
			return
		}
		if !slices.Equal(r.Header.Values("A2A-Version"), []string{"1.0"}) {
			fail(400, "INVALID_ARGUMENT", "Use A2A-Version 1.0.")
			return
		}
		path, contextID, err := invocation(r.Body, skill.ID)
		if err != nil {
			fail(400, "INVALID_ARGUMENT", "Send one user data part with valid arguments.")
			return
		}
		result, err := invoke(r.Context(), client, base, path, apiKey)
		if err != nil {
			fail(502, "UNAVAILABLE", "The upstream API did not return an approved response.")
			return
		}
		reply := a2a.NewMessage(a2a.MessageRoleAgent, a2a.NewDataPart(result))
		reply.ContextID = contextID
		w.Header().Set("Content-Type", media)
		json.NewEncoder(w).Encode(map[string]any{"message": reply})
	})
	listener := &http.Server{Addr: address, Handler: handler, ReadTimeout: 5*time.Second, WriteTimeout: 12*time.Second, MaxHeaderBytes: limit}
	log.Fatal(listener.ListenAndServe())
}

func bounded(input io.Reader) ([]byte, error) {
	body, err := io.ReadAll(io.LimitReader(input, limit+1))
	if err != nil || len(body) > limit || !utf8.Valid(body) || !json.Valid(body) {
		return nil, rejected
	}
	return body, nil
}

func invocation(input io.Reader, operation string) (string, string, error) {
	body, err := bounded(input)
	var request a2a.SendMessageRequest
	if err != nil || json.Unmarshal(body, &request) != nil {
		return "", "", rejected
	}
	m := request.Message
	if m == nil || m.Role != a2a.MessageRoleUser || strings.TrimSpace(m.ID) == "" || m.TaskID != "" ||
		len(m.Parts) != 1 || m.Parts[0] == nil {
		return "", "", rejected
	}
	if cfg := request.Config; cfg != nil && (cfg.PushConfig != nil ||
		len(cfg.AcceptedOutputModes) > 0 && !slices.Contains(cfg.AcceptedOutputModes, jsonMedia)) {
		return "", "", rejected
	}
	var raw struct {
		Message struct {
			Parts []struct{ Data map[string]any }
		}
	}
	decoder := json.NewDecoder(bytes.NewReader(body))
	decoder.UseNumber()
	if decoder.Decode(&raw) != nil || len(raw.Message.Parts) != 1 {
		return "", "", rejected
	}
	data := raw.Message.Parts[0].Data
	args, ok := data["arguments"].(map[string]any)
	if !ok || len(data) != 2 || data["operation"] != operation || len(args) != len(rules) {
		return "", "", rejected
	}
	path := pathTemplate
	for key, rule := range rules {
		segment, err := pathValue(args[key], rule)
		if err != nil {
			return "", "", rejected
		}
		path = strings.ReplaceAll(path, "{"+key+"}", segment)
	}
	if strings.TrimSpace(m.ContextID) == "" {
		m.ContextID = a2a.NewContextID()
	}
	return path, m.ContextID, nil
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
	var data map[string]any
	decoder := json.NewDecoder(bytes.NewReader(body))
	decoder.UseNumber()
	if decoder.Decode(&data) != nil || data == nil {
		return nil, rejected
	}
	if integerMap {
		return projectIntegerMap(data), nil
	}
	result := map[string]any{}
	for field, kind := range fields {
		if value, exists := data[field]; exists && matches(value, kind) {
			result[field] = value
		}
	}
	return result, nil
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

func protectedSettings(origin *url.URL) (string, string) {
	if keyHeader == "" {
		return "", ""
	}
	if origin.Scheme != "https" || !validOriginSetting(origin.String(), origin) {
		log.Fatal("Protected reads require an HTTPS origin with a DNS host.")
	}
	apiKey := os.Getenv("AGENT_UPSTREAM_API_KEY")
	if len(apiKey) > 2048 || !apiKeyPattern.MatchString(apiKey) {
		log.Fatal("Set AGENT_UPSTREAM_API_KEY to a printable API key without spaces.")
	}
	token := os.Getenv("AGENT_ACCESS_TOKEN")
	if !accessTokenPattern.MatchString(token) {
		log.Fatal("Set AGENT_ACCESS_TOKEN to a 32 to 256 character bearer token.")
	}
	return apiKey, "Bearer " + token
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
	if method != "GET" && method != "HEAD" {
		log.Fatal("Invalid generated read.")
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
		Timeout: 5 * time.Second,
		Transport: &http.Transport{DialContext: dial, DisableCompression: true, DisableKeepAlives: true, MaxResponseHeaderBytes: limit},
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
