package main

import (
	"bytes"
	"context"
	"encoding/json"
	"log"
	"strings"

	"github.com/modelcontextprotocol/go-sdk/mcp"
)

const server = @@SERVER@@
const method = @@METHOD@@
const pathTemplate = @@PATH@@
const keyHeader = @@KEY_HEADER@@

func main() {
	origin := upstreamOrigin()
	headers := upstreamHeaders(origin)
	client := upstreamClient(origin)
	base := strings.TrimSuffix(origin.String(), "/")
	service := mcp.NewServer(&mcp.Implementation{Name: @@TITLE@@, Version: "1.0.0"}, nil)
	service.AddTool(&mcp.Tool{
		Name:        @@ID@@,
		Description: @@SUMMARY@@,
		InputSchema: json.RawMessage(@@SCHEMA_TEXT@@),
	}, func(ctx context.Context, call *mcp.CallToolRequest) (*mcp.CallToolResult, error) {
		args := make(map[string]any)
		if raw := call.Params.Arguments; len(raw) != 0 {
			decoder := json.NewDecoder(bytes.NewReader(raw))
			decoder.UseNumber()
			if decoder.Decode(&args) != nil || args == nil {
				return toolFailure("Send valid operation arguments."), nil
			}
		}
		for name := range rules {
			if _, quoted := args[name].(string); quoted && rules[name].Type == "" {
				return toolFailure("Send a JSON integer for the path parameter."), nil
			}
		}
		outbound, err := buildRequest(args)
		if err != nil {
			return toolFailure("Send valid operation arguments."), nil
		}
		result, err := invoke(ctx, client, base, outbound, headers)
		if err != nil {
			return toolFailure("The upstream API did not return an approved response."), nil
		}
		body, err := json.Marshal(result)
		if err != nil {
			return toolFailure("The upstream API did not return an approved response."), nil
		}
		return &mcp.CallToolResult{Content: []mcp.Content{&mcp.TextContent{Text: string(body)}}}, nil
	})
	if err := service.Run(context.Background(), &mcp.StdioTransport{MaxLineLength: limit}); err != nil {
		log.Fatal("The MCP connection closed with an error.")
	}
}

func toolFailure(message string) *mcp.CallToolResult {
	return &mcp.CallToolResult{IsError: true, Content: []mcp.Content{&mcp.TextContent{Text: message}}}
}
