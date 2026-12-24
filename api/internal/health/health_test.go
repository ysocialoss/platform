package health

import (
	"context"
	"errors"
	"net/http"
	"net/http/httptest"
	"testing"

	"github.com/gorilla/mux"
)

type fakeDatabase struct {
	err   error
	calls int
}

func (f *fakeDatabase) Ping(context.Context) error {
	f.calls++
	return f.err
}

func TestReady(t *testing.T) {
	tests := map[string]struct {
		err  error
		want int
	}{
		"database up":   {nil, http.StatusOK},
		"database down": {errors.New("connection refused"), http.StatusServiceUnavailable},
	}
	for name, tt := range tests {
		t.Run(name, func(t *testing.T) {
			database := &fakeDatabase{err: tt.err}
			router := mux.NewRouter()
			New(database).Register(router)

			for range 3 {
				w := httptest.NewRecorder()
				router.ServeHTTP(w, httptest.NewRequest(http.MethodGet, "/ready", nil))
				if w.Code != tt.want {
					t.Errorf("status = %d, want %d", w.Code, tt.want)
				}
			}
			if database.calls != 1 {
				t.Errorf("database pinged %d times, want 1", database.calls)
			}
		})
	}
}

func TestReadyWhileDraining(t *testing.T) {
	h := New(&fakeDatabase{})
	router := mux.NewRouter()
	h.Register(router)
	h.BeginDraining()

	for path, want := range map[string]int{
		"/ready": http.StatusServiceUnavailable,
		"/live":  http.StatusOK,
	} {
		w := httptest.NewRecorder()
		router.ServeHTTP(w, httptest.NewRequest(http.MethodGet, path, nil))
		if w.Code != want {
			t.Errorf("%s status = %d, want %d", path, w.Code, want)
		}
	}
}
