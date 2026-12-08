package main

import (
	"context"
	"net/http"

	"github.com/a2aproject/a2a-go/v2/a2a"
)

const server = @@SERVER@@
const method = @@METHOD@@
const pathTemplate = @@PATH@@
const keyHeader = @@KEY_HEADER@@

func main() {
	skill := a2a.AgentSkill{
		ID: @@ID@@, Name: @@SUMMARY@@,
		Description: method + " " + pathTemplate,
		Tags:        []string{"rest-operation"},
	}
	serve(@@TITLE@@, skill)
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
