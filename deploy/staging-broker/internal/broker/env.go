package broker

import (
	"crypto/rand"
	"encoding/hex"
	"sort"
	"strconv"
	"strings"
	"time"

	"github.com/ysocialoss/platform/deploy/staging-broker/internal/kube"
)

const prefix = "staging.ysocial.dev/"

const (
	annRun        = prefix + "run"
	annOwner      = prefix + "owner"
	annPhase      = prefix + "phase"
	annCreated    = prefix + "created"
	annDeployed   = prefix + "deployed"
	annExpires    = prefix + "expires"
	annDrainAt    = prefix + "drain-at"
	annDrainWhy   = prefix + "drain-reason"
	annPinned     = prefix + "pinned"
	annPlanePin   = prefix + "plane-pinned"
	annActivity   = prefix + "activity"
	annItems      = prefix + "work-items"
	annStage      = prefix + "plane-stage"
	annPR         = prefix + "pull-request"
	annAPKRun     = prefix + "apk-run"
	annMessage    = prefix + "message"
	annFailedOnce = prefix + "failed-reported"
)

type Phase string

const (
	Provisioning Phase = "provisioning"
	Awake        Phase = "awake"
	Asleep       Phase = "asleep"
	Draining     Phase = "draining"
	Failed       Phase = "failed"
)

const (
	maxLifetime   = 30 * 24 * time.Hour
	ttlGrace      = 12 * time.Hour
	prGrace       = 6 * time.Hour
	branchGrace   = time.Hour
	planeGrace    = 24 * time.Hour
	testingTTL    = 72 * time.Hour
	extendStep    = 72 * time.Hour
	provisionWait = 20 * time.Minute
)

type Env struct {
	P kube.Provider
}

func (e Env) Slug() string          { return e.P.Spec.DefaultValues["slug"] }
func (e Env) Branch() string        { return e.P.Spec.DefaultValues["branch"] }
func (e Env) SHA() string           { return e.P.Spec.DefaultValues["sha"] }
func (e Env) Owner() string         { return e.P.Metadata.Annotations[annOwner] }
func (e Env) Phase() Phase          { return Phase(e.P.Metadata.Annotations[annPhase]) }
func (e Env) Awake() bool           { return e.P.Spec.DefaultValues["awake"] == "true" }
func (e Env) Input(k string) string { return e.P.Spec.DefaultValues[k] }

func (e Env) Ann(k string) string { return e.P.Metadata.Annotations[k] }

func (e Env) Time(k string) time.Time {
	t, _ := time.Parse(time.RFC3339, e.P.Metadata.Annotations[k])
	return t
}

func (e Env) Int(k string) int64 {
	n, _ := strconv.ParseInt(e.P.Metadata.Annotations[k], 10, 64)
	return n
}

func (e Env) Pinned() bool {
	return e.Ann(annPinned) == "true" || e.Ann(annPlanePin) == "true"
}

func (e Env) Items() []string {
	if e.Ann(annItems) == "" {
		return nil
	}
	return strings.Split(e.Ann(annItems), ",")
}

func (e *Env) Set(k, v string) {
	if e.P.Metadata.Annotations == nil {
		e.P.Metadata.Annotations = map[string]string{}
	}
	if v == "" {
		delete(e.P.Metadata.Annotations, k)
		return
	}
	e.P.Metadata.Annotations[k] = v
}

func (e *Env) SetTime(k string, t time.Time) {
	if t.IsZero() {
		e.Set(k, "")
		return
	}
	e.Set(k, t.UTC().Format(time.RFC3339))
}

func (e *Env) SetInput(k, v string) {
	if e.P.Spec.DefaultValues == nil {
		e.P.Spec.DefaultValues = map[string]string{}
	}
	e.P.Spec.DefaultValues[k] = v
}

func (e *Env) SetPhase(p Phase) {
	e.Set(annPhase, string(p))
	e.SetInput("awake", strconv.FormatBool(p == Provisioning || p == Awake || p == Failed))
	e.SetInput("serving", strconv.FormatBool(p == Awake))
}

func (e *Env) Drain(now time.Time, grace time.Duration, reason string) {
	if e.Phase() == Draining && !e.Time(annDrainAt).IsZero() && !now.Add(grace).Before(e.Time(annDrainAt)) {
		return
	}
	e.SetPhase(Draining)
	e.SetTime(annDrainAt, now.Add(grace))
	e.Set(annDrainWhy, reason)
}

func (e *Env) Rescue() {
	if e.Phase() != Draining {
		return
	}
	e.SetPhase(Asleep)
	e.Set(annDrainAt, "")
	e.Set(annDrainWhy, "")
}

func (e *Env) Extend(now time.Time, lifetime time.Duration) {
	expires := now.Add(lifetime)
	if limit := e.Time(annCreated).Add(maxLifetime); !e.Time(annCreated).IsZero() && expires.After(limit) {
		expires = limit
	}
	if expires.After(e.Time(annExpires)) {
		e.SetTime(annExpires, expires)
	}
}

func Name(slug string) string { return "env-" + slug }

func Credentials(slug string) string { return "cred-" + slug }

func Namespace(slug string) string { return "ys-stg-" + slug }

func randomHex(n int) string {
	b := make([]byte, n)
	if _, err := rand.Read(b); err != nil {
		panic(err)
	}
	return hex.EncodeToString(b)
}

const passwordAlphabet = "abcdefghjkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"

func password() string {
	limit := byte(256 - 256%len(passwordAlphabet))
	out := make([]byte, 0, 20)
	buf := make([]byte, 32)
	for len(out) < 20 {
		if _, err := rand.Read(buf); err != nil {
			panic(err)
		}
		for _, b := range buf {
			if b < limit && len(out) < 20 {
				out = append(out, passwordAlphabet[int(b)%len(passwordAlphabet)])
			}
		}
	}
	return string(out)
}

var Personas = []string{"newbie", "waiting", "creator", "popular", "blocker", "blocked", "moderator", "admin", "suspended"}

func PasswordKey(persona string) string {
	return "SEED_PASSWORD_" + strings.ToUpper(persona)
}

func newCredentials() map[string]string {
	values := map[string]string{"SESSION_ENCRYPTION_KEY": randomHex(32)}
	rotatePasswords(values)
	return values
}

func rotatePasswords(values map[string]string) {
	for _, p := range Personas {
		values[PasswordKey(p)] = password()
	}
}

func byLastUse(envs []Env) []Env {
	out := append([]Env(nil), envs...)
	sort.Slice(out, func(i, j int) bool { return lastUse(out[i]).Before(lastUse(out[j])) })
	return out
}

func lastUse(e Env) time.Time {
	t := e.Time(annActivity)
	if d := e.Time(annDeployed); d.After(t) {
		t = d
	}
	return t
}
