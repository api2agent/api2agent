package main

import (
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
