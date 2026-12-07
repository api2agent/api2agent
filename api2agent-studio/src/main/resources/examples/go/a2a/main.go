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
		Tags: []string{"rest-read"},
	}
	serve(@@TITLE@@, skill)
}

func invoke(ctx context.Context, client *http.Client, origin, path, apiKey string) (any, error) {
	request, err := http.NewRequestWithContext(ctx, method, origin+path, nil)
	if err != nil {
		return nil, err
	}
	request.Header.Set("Accept", "application/json")
	if keyHeader != "" {
		request.Header.Set(keyHeader, apiKey)
	}
	response, err := client.Do(request)
	if err != nil {
		return nil, err
	}
	defer response.Body.Close()
	return project(response)
}
