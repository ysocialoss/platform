package server

import (
	"net/http"

	"github.com/gorilla/mux"

	"ysocial.cc/api/internal/health"
	"ysocial.cc/api/internal/respond"
)

func New(healthChecks *health.Health) http.Handler {
	router := mux.NewRouter()
	router.NotFoundHandler = http.HandlerFunc(handleNotFound)
	router.MethodNotAllowedHandler = http.HandlerFunc(handleMethodNotAllowed)

	healthChecks.Register(router)

	return router
}

func handleNotFound(w http.ResponseWriter, r *http.Request) {
	respond.Error(w, http.StatusNotFound, "route_not_found")
}

func handleMethodNotAllowed(w http.ResponseWriter, r *http.Request) {
	respond.Error(w, http.StatusMethodNotAllowed, "method_not_allowed")
}
