package kube

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"
)

func TestStateCreatesThenUpdates(t *testing.T) {
	var stored *ConfigMap
	var methods []string
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		methods = append(methods, r.Method)
		if r.Method == http.MethodGet {
			if stored == nil {
				w.WriteHeader(http.StatusNotFound)
				return
			}
			json.NewEncoder(w).Encode(stored)
			return
		}
		var m ConfigMap
		json.NewDecoder(r.Body).Decode(&m)
		if stored != nil && m.Metadata.ResourceVersion != stored.Metadata.ResourceVersion {
			w.WriteHeader(http.StatusConflict)
			return
		}
		m.Metadata.ResourceVersion += "1"
		stored = &m
		json.NewEncoder(w).Encode(m)
	}))
	defer server.Close()
	s := &State{Client: &Client{Host: server.URL, HTTP: server.Client()}, Namespace: "ns", Name: "state"}
	data, err := s.Load(t.Context())
	if err != nil || len(data) != 0 {
		t.Fatalf("load %v, %v", data, err)
	}
	for _, value := range []string{"1", "2"} {
		if err := s.Save(t.Context(), map[string]string{"k": value}); err != nil {
			t.Fatal(err)
		}
	}
	data, err = s.Load(t.Context())
	if err != nil || data["k"] != "2" || methods[1] != http.MethodPost || methods[2] != http.MethodPut {
		t.Fatalf("data %v, methods %v, %v", data, methods, err)
	}
}
