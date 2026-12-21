import { useEffect, useState, type FormEvent } from "react";
import { Link } from "react-router";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { usePageTitle } from "@/hooks/use-page-title";
import { AuthShell, InitialAvatar } from "./auth-shell";

type Persona = { name: string; description: string; role: string; state: string };

export function StagingLoginPage() {
  usePageTitle("Staging login");
  const [personas, setPersonas] = useState<Persona[] | null | undefined>(undefined);
  const [persona, setPersona] = useState("");
  const [password, setPassword] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    const controller = new AbortController();
    fetch("/auth/staging/personas", { signal: controller.signal, credentials: "same-origin" })
      .then((response) => (response.ok ? response.json() : null))
      .then((body: { personas: Persona[] } | null) => {
        setPersonas(body?.personas ?? null);
        setPersona(body?.personas[0]?.name ?? "");
      })
      .catch(() => {
        if (!controller.signal.aborted) setPersonas(null);
      });
    return () => controller.abort();
  }, []);

  async function submit(event: FormEvent) {
    event.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const response = await fetch("/auth/staging/login", {
        method: "POST",
        credentials: "same-origin",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ persona, password }),
      });
      if (!response.ok) {
        setError(response.status === 429 ? "Too many tries, wait a few minutes." : "Wrong persona or password.");
        return;
      }
      const { needsOnboarding } = (await response.json()) as { needsOnboarding: boolean };
      window.location.assign(needsOnboarding ? "/onboarding" : "/");
    } catch {
      setError("That didn't work. Give it another try.");
    } finally {
      setBusy(false);
    }
  }

  return (
    <AuthShell
      label="Staging login"
      tag="staging"
      action={<Link to="/" className="ap-top-link">Back to the feed</Link>}
    >
      <h1 className="ap-title">Pick a test persona</h1>
      {personas === undefined && <p className="ap-text">Loading personas...</p>}
      {personas === null && <p className="ap-text">Persona login is not available here.</p>}
      {personas && (
        <form onSubmit={submit} className="grid gap-2">
          <ul className="ap-providers" role="radiogroup" aria-label="Persona">
            {personas.map((item) => (
              <li key={item.name}>
                <button
                  type="button"
                  role="radio"
                  aria-checked={persona === item.name}
                  className="ap-provider"
                  onClick={() => setPersona(item.name)}
                >
                  <InitialAvatar name={item.name} />
                  <span>
                    @{item.name}
                    <span className="ap-provider-note">{item.description}</span>
                  </span>
                </button>
              </li>
            ))}
          </ul>
          <label className="ap-text" htmlFor="staging-password">Persona password</label>
          <Input
            id="staging-password"
            type="password"
            autoComplete="current-password"
            value={password}
            onChange={(event) => setPassword(event.target.value)}
            required
          />
          {error && <p role="alert" className="ap-error">{error}</p>}
          <Button type="submit" className="mt-3 w-full" disabled={busy || !persona || !password}>
            {busy ? "Signing in..." : `Continue as @${persona}`}
          </Button>
        </form>
      )}
    </AuthShell>
  );
}
