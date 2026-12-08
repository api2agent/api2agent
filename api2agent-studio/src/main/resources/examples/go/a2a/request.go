package main

import (
	"bytes"
	"encoding/base64"
	"encoding/json"
	"log"
	"maps"
	"math"
	"net/http"
	"net/url"
	"os"
	"reflect"
	"regexp"
	"slices"
	"strings"
	"time"
	"unicode/utf8"
)

type schemaRule struct {
	Type       string
	Format     string
	Properties map[string]schemaRule
	Required   []string
	Items      *schemaRule
	Enum       []any
	Minimum    *float64
	Maximum    *float64
	MinLength  *int
	MaxLength  *int
	MinItems   *int
	MaxItems   *int
	Setting    string
}

type fieldBinding struct {
	Schema   schemaRule
	Required bool
	Explode  bool
	Setting  string
}

type bodyBinding struct {
	Schema    schemaRule
	Required  bool
	MediaType string
}

type requestBindings struct {
	Query           map[string]fieldBinding
	Headers         map[string]fieldBinding
	Body            *bodyBinding
	Sensitive       bool
	RequiresHTTPS   bool
	Bearer          bool
	CallerProtected bool
}

type outboundRequest struct {
	path, mediaType string
	headers         http.Header
	body            []byte
}

var requestRules = settings[requestBindings](@@REQUEST_TEXT@@)
var bearerPattern = regexp.MustCompile(`^[A-Za-z0-9._~+/-]+=*$`)

func protectedSettings(origin *url.URL) (http.Header, string) {
	if requestRules.Sensitive && os.Getenv("AGENT_ALLOW_SENSITIVE_OPERATIONS") != "true" {
		log.Fatal("Set AGENT_ALLOW_SENSITIVE_OPERATIONS=true to enable the generated action.")
	}
	if (requestRules.RequiresHTTPS || keyHeader != "" || requestRules.Bearer || requestRules.Sensitive && !isLoopbackHTTP(origin)) &&
		(origin.Scheme != "https" || !validOriginSetting(origin.String(), origin)) {
		log.Fatal("This operation requires an HTTPS origin with a DNS host.")
	}
	headers := make(http.Header)
	if keyHeader != "" {
		apiKey := configuredSecret("AGENT_UPSTREAM_API_KEY")
		if len(apiKey) > 2048 || !apiKeyPattern.MatchString(apiKey) {
			log.Fatal("Set AGENT_UPSTREAM_API_KEY to a printable API key without spaces.")
		}
		headers.Set(keyHeader, apiKey)
	}
	if requestRules.Bearer {
		token := configuredSecret("AGENT_UPSTREAM_ACCESS_TOKEN")
		if len(token) > 4096 || !bearerPattern.MatchString(token) {
			log.Fatal("Set AGENT_UPSTREAM_ACCESS_TOKEN to a valid upstream bearer token.")
		}
		headers.Set("Authorization", "Bearer "+token)
	}
	for name, binding := range requestRules.Headers {
		value := configuredSecret(binding.Setting)
		if value == "" && !binding.Required {
			continue
		}
		if origin.Scheme != "https" || len(value) > 2048 || !apiKeyPattern.MatchString(value) ||
			!binding.Schema.validString(value) {
			log.Fatal("Configure a valid value for " + binding.Setting + " and use HTTPS.")
		}
		headers.Set(name, value)
	}
	if !(requestRules.CallerProtected || requestRules.Sensitive || keyHeader != "" || requestRules.Bearer) {
		return headers, ""
	}
	token := configuredSecret("AGENT_ACCESS_TOKEN")
	if !accessTokenPattern.MatchString(token) {
		log.Fatal("Set AGENT_ACCESS_TOKEN to a 32 to 256 character bearer token.")
	}
	return headers, "Bearer " + token
}

func configuredSecret(name string) string {
	value := os.Getenv(name)
	if value == "REPLACE_ME" {
		return ""
	}
	return value
}

func buildRequest(args map[string]any) (outboundRequest, error) {
	out := outboundRequest{path: pathTemplate}
	consumed := 0
	for key, rule := range rules {
		segment, err := pathValue(args[key], rule)
		if err != nil {
			return out, err
		}
		out.path = strings.ReplaceAll(out.path, "{"+key+"}", segment)
		consumed++
	}
	var queryParts []string
	for _, name := range slices.Sorted(maps.Keys(requestRules.Query)) {
		field := requestRules.Query[name]
		value, supplied := args[name]
		if field.Setting != "" {
			if supplied {
				return out, rejected
			}
			configured := configuredSecret(field.Setting)
			value, supplied = configured, configured != ""
		} else if supplied {
			consumed++
		}
		if !supplied {
			if field.Required {
				return out, rejected
			}
			continue
		}
		queryPart, err := queryNames(name, field, value)
		if err != nil {
			return out, err
		}
		queryParts = append(queryParts, queryPart...)
	}
	if len(queryParts) != 0 {
		out.path += "?" + strings.Join(queryParts, "&")
	}

	if requestRules.Body != nil {
		body, supplied := args["body"]
		if supplied {
			consumed++
			data, err := bindBody(*requestRules.Body, body)
			if err != nil || len(data) > limit {
				return out, rejected
			}
			out.body = data
			out.mediaType = requestRules.Body.MediaType
		} else if requestRules.Body.Required {
			return out, rejected
		}
	}
	if consumed != len(args) {
		return out, rejected
	}
	return out, nil
}

func queryNames(name string, field fieldBinding, value any) ([]string, error) {
	validated, err := field.Schema.bind(value)
	if err != nil {
		return nil, err
	}
	key := url.QueryEscape(name) + "="
	if text, ok := validated.(string); ok {
		return []string{key + url.QueryEscape(text)}, nil
	}
	items, ok := validated.([]any)
	if !ok || len(items) == 0 {
		return nil, rejected
	}
	var values []string
	for _, item := range items {
		text, ok := item.(string)
		if !ok {
			return nil, rejected
		}
		safe := url.QueryEscape(text)
		if field.Explode {
			safe = key + safe
		}
		values = append(values, safe)
	}
	if field.Explode {
		return values, nil
	}
	return []string{key + strings.Join(values, ",")}, nil
}

func bindBody(binding bodyBinding, value any) ([]byte, error) {
	switch binding.MediaType {
	case "application/json":
		bound, err := binding.Schema.bind(value)
		if err != nil {
			return nil, err
		}
		return json.Marshal(bound)
	case "application/octet-stream":
		input, ok := value.(string)
		if ok && len(input) <= limit {
			data, err := base64.StdEncoding.Strict().DecodeString(input)
			if err == nil && base64.StdEncoding.EncodeToString(data) == input {
				return data, nil
			}
		}
	}
	return nil, rejected
}

func inSize(size int, minimum, maximum *int) bool {
	return (minimum == nil || size >= *minimum) && (maximum == nil || size <= *maximum)
}

func (schema schemaRule) validString(text string) bool {
	if strings.ContainsRune(text, 0) || !inSize(utf8.RuneCountInString(text), schema.MinLength, schema.MaxLength) ||
		len(schema.Enum) != 0 && !slices.ContainsFunc(schema.Enum, func(entry any) bool { return reflect.DeepEqual(entry, text) }) {
		return false
	}
	switch schema.Format {
	case "":
		return true
	case "date-time":
		_, err := time.Parse(time.RFC3339, text)
		return err == nil
	case "date":
		_, err := time.Parse(time.DateOnly, text)
		return err == nil
	case "uri":
		value, err := url.Parse(text)
		return err == nil && value.IsAbs()
	default:
		return false
	}
}

func (schema schemaRule) bind(value any) (any, error) {
	if len(schema.Enum) != 0 && !slices.ContainsFunc(schema.Enum, func(entry any) bool { return reflect.DeepEqual(entry, value) }) {
		return nil, rejected
	}
	switch schema.Type {
	case "object":
		object, ok := value.(map[string]any)
		if !ok {
			break
		}
		result := make(map[string]any, len(object))
		for name := range object {
			if _, allowed := schema.Properties[name]; !allowed {
				return nil, rejected
			}
		}
		for name, child := range schema.Properties {
			field, supplied := object[name]
			if child.Setting != "" {
				if supplied {
					return nil, rejected
				}
				configured := configuredSecret(child.Setting)
				if len(configured) > 2048 {
					return nil, rejected
				}
				field, supplied = configured, configured != ""
			}
			if !supplied {
				if slices.Contains(schema.Required, name) {
					return nil, rejected
				}
				continue
			}
			bound, err := child.bind(field)
			if err != nil {
				return nil, err
			}
			result[name] = bound
		}
		return result, nil
	case "array":
		items, ok := value.([]any)
		if !ok || schema.Items == nil || !inSize(len(items), schema.MinItems, schema.MaxItems) {
			break
		}
		result := make([]any, 0, len(items))
		for _, item := range items {
			bound, err := schema.Items.bind(item)
			if err != nil {
				return nil, err
			}
			result = append(result, bound)
		}
		return result, nil
	case "string":
		if text, ok := value.(string); ok && schema.validString(text) {
			return text, nil
		}
	case "integer", "number":
		number, ok := value.(json.Number)
		if !ok {
			break
		}
		if schema.Type == "integer" {
			exact, err := integer(number)
			if err != nil || schema.Format == "int32" && (exact < math.MinInt32 || exact > math.MaxInt32) {
				break
			}
		}
		numeric, err := number.Float64()
		if err == nil && (schema.Minimum == nil || numeric >= *schema.Minimum) && (schema.Maximum == nil || numeric <= *schema.Maximum) {
			return number, nil
		}
	case "boolean":
		if _, ok := value.(bool); ok {
			return value, nil
		}
	}
	return nil, rejected
}

func (out outboundRequest) create(method, origin string, headers http.Header) (*http.Request, error) {
	request, err := http.NewRequest(method, origin+out.path, bytes.NewReader(out.body))
	if err != nil {
		return nil, err
	}
	request.Header = headers.Clone()
	request.Header.Set("Accept", jsonMedia)
	if out.mediaType != "" {
		request.Header.Set("Content-Type", out.mediaType)
	}
	return request, nil
}
