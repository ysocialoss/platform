package server

import (
	"net/http"

	"github.com/gorilla/mux"

	"ysocial.cc/api/internal/respond"
)

func New() http.Handler {
	router := mux.NewRouter()
	router.NotFoundHandler = http.HandlerFunc(handleNotFound)
	router.MethodNotAllowedHandler = http.HandlerFunc(handleMethodNotAllowed)
	return router
}

func handleNotFound(w http.ResponseWriter, r *http.Request) {
	respond.Error(w, http.StatusNotFound, "route_not_found")
}

func handleMethodNotAllowed(w http.ResponseWriter, r *http.Request) {
	respond.Error(w, http.StatusMethodNotAllowed, "method_not_allowed")
}
