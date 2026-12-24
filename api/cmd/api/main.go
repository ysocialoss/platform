package main

import (
	"log"
	"net/http"

	"github.com/joho/godotenv"

	"ysocial.cc/api/internal/server"
)

func main() {
	_ = godotenv.Load()

	log.Println("Listening on :3100")
	log.Fatal(http.ListenAndServe(":3100", server.New()))
}
