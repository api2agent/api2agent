package main

import (
	"bytes"
	"crypto/subtle"
	"encoding/json"
	"io"
	"log"
	"mime"
	"net/http"
	"regexp"
	"slices"
	"strings"
	"time"

	"github.com/a2aproject/a2a-go/v2/a2a"
)

const address = "127.0.0.1:8080"

var accessTokenPattern = regexp.MustCompile(`^[A-Za-z0-9._~+/-]{32,256}$`)

func callerAuthorization() string {
	if !(requestRules.CallerProtected || requestRules.Sensitive || keyHeader != "" || requestRules.Bearer) {
		return ""
	}
	token := configuredSecret("AGENT_ACCESS_TOKEN")
	if !accessTokenPattern.MatchString(token) {
		log.Fatal("Set AGENT_ACCESS_TOKEN to a 32 to 256 character bearer token.")
	}
	return "Bearer " + token
}

func serve(title string, skill a2a.AgentSkill) {
	origin := upstreamOrigin()
	headers := upstreamHeaders(origin)
	authorization := callerAuthorization()
	client := upstreamClient(origin)
	base := strings.TrimSuffix(origin.String(), "/")
	card := a2a.AgentCard{
		Name: title, Description: skill.Description, Version: "1.0.0",
		SupportedInterfaces: []*a2a.AgentInterface{a2a.NewAgentInterface("http://"+address, a2a.TransportProtocolHTTPJSON)},
		DefaultInputModes:   []string{jsonMedia}, DefaultOutputModes: []string{jsonMedia},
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
		outbound, contextID, err := invocation(r.Body, skill.ID)
		if err != nil {
			fail(400, "INVALID_ARGUMENT", "Send one user data part with valid arguments.")
			return
		}
		result, err := invoke(r.Context(), client, base, outbound, headers)
		if err != nil {
			fail(502, "UNAVAILABLE", "The upstream API did not return an approved response.")
			return
		}
		reply := a2a.NewMessage(a2a.MessageRoleAgent, a2a.NewDataPart(result))
		reply.ContextID = contextID
		w.Header().Set("Content-Type", media)
		json.NewEncoder(w).Encode(map[string]any{"message": reply})
	})
	listener := &http.Server{Addr: address, Handler: handler, ReadTimeout: 5 * time.Second, WriteTimeout: 12 * time.Second, MaxHeaderBytes: limit}
	log.Fatal(listener.ListenAndServe())
}

func invocation(input io.Reader, operation string) (outboundRequest, string, error) {
	body, err := bounded(input)
	var request a2a.SendMessageRequest
	if err != nil || json.Unmarshal(body, &request) != nil {
		return outboundRequest{}, "", rejected
	}
	m := request.Message
	if m == nil || m.Role != a2a.MessageRoleUser || strings.TrimSpace(m.ID) == "" || m.TaskID != "" ||
		len(m.Parts) != 1 || m.Parts[0] == nil {
		return outboundRequest{}, "", rejected
	}
	if cfg := request.Config; cfg != nil && (cfg.PushConfig != nil ||
		len(cfg.AcceptedOutputModes) > 0 && !slices.Contains(cfg.AcceptedOutputModes, jsonMedia)) {
		return outboundRequest{}, "", rejected
	}
	var raw struct {
		Message struct {
			Parts []struct{ Data map[string]any }
		}
	}
	decoder := json.NewDecoder(bytes.NewReader(body))
	decoder.UseNumber()
	if decoder.Decode(&raw) != nil || len(raw.Message.Parts) != 1 {
		return outboundRequest{}, "", rejected
	}
	data := raw.Message.Parts[0].Data
	args, ok := data["arguments"].(map[string]any)
	if !ok || len(data) != 2 || data["operation"] != operation {
		return outboundRequest{}, "", rejected
	}
	outbound, err := buildRequest(args)
	if err != nil {
		return outboundRequest{}, "", err
	}
	if strings.TrimSpace(m.ContextID) == "" {
		m.ContextID = a2a.NewContextID()
	}
	return outbound, m.ContextID, nil
}
