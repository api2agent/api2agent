package main

import (
	"context"
	"net/http"

	"github.com/a2aproject/a2a-go/v2/a2a"
)

const server = @@SERVER@@
const method = @@METHOD@@
const pathTemplate = @@PATH@@

func main() {
	skill := a2a.AgentSkill{
		ID: @@ID@@, Name: @@SUMMARY@@,
		Description: method + " " + pathTemplate,
		Tags: []string{"rest-read"},
	}
	serve(@@TITLE@@, skill)
}

func invoke(ctx context.Context, client *http.Client, origin string, path string) (any, error) {
	request, err := http.NewRequestWithContext(ctx, method, origin+path, nil)
	if err != nil {
		return nil, err
	}
	request.Header.Set("Accept", "application/json")
	response, err := client.Do(request)
	if err != nil {
		return nil, err
	}
	defer response.Body.Close()
	return project(response)
}
