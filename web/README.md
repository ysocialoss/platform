# ysocial web

> _The main ysocial web client: a React single-page app served by Caddy._

This is the browser client for ysocial, built with React 19, Vite and TypeScript. It talks to the [API](https://github.com/ysocialoss/api) through `/api` and `/auth`, and uses the shared Kotlin Multiplatform core ([`../shared`](../shared)) for API contracts, API calls and authentication. That library is built from source in this monorepo and imported as `@ysocialoss/shared`.

Full documentation lives at [docs.ysocial.cc](https://docs.ysocial.cc).

## Highlights

- Single-page app that works on direct visits to `/@handle` and nested routes
- Production image runs Caddy as a non-root user with a read-only root filesystem and no capabilities
- Hashed assets are cached forever, everything else is `no-cache`
- `GET /healthz` for container and Kubernetes probes, without touching the API
- Builds the shared library from source, with live rebuilds while you edit it

## Overview

In production Caddy serves the built files from `dist` and forwards `/api`, `/auth` and their subpaths to the API without stripping the prefix. API errors stay API responses. All other requests serve existing files from `dist` or fall back to `index.html` (Caddy's [SPA pattern](https://caddyserver.com/docs/caddyfile/patterns#single-page-apps-spas)).

Errors from the API are shown with a trace code such as `YS-2004`. See the [error code reference](https://docs.ysocial.cc/reference/error-codes).

## Usage

Needs Node 24, pnpm and a JDK (17 or newer) for building `../shared`.

```sh
pnpm install
pnpm dev
```

The dev server runs on port 3000 and proxies `/api` and `/auth` to the API on port 3100 (override with `API_URL`). Other scripts:

| Script              | What it does                                                                            |
| ------------------- | --------------------------------------------------------------------------------------- |
| `pnpm build`        | Build the shared library, then type-check and build the app and the push service worker |
| `pnpm preview`      | Serve the production build locally                                                      |
| `pnpm test`         | Run the Playwright tests                                                                |
| `pnpm lint`         | Run ESLint                                                                              |
| `pnpm typecheck`    | Build the shared library, then type-check with `tsc`                                    |
| `pnpm shared:build` | Build the shared library for the browser                                                |
| `pnpm shared:watch` | Rebuild the shared library whenever its Kotlin sources change                           |
| `pnpm format`       | Format with Prettier                                                                    |

## Installation

### The shared library

`@ysocialoss/shared` is not installed from a registry. `package.json` links it to `../shared/sharedLogic/build/dist/js/productionLibrary`, the browser build of the Kotlin Multiplatform library in this monorepo. `pnpm dev`, `pnpm build` and `pnpm typecheck` run `pnpm shared:build` first, which runs Gradle in `../shared`, so the app always uses the shared sources of this checkout.

To work on the library and the web app at the same time, run `pnpm shared:watch` in a second terminal next to `pnpm dev`. Vite reloads the page after each rebuild.

Before the first build, `pnpm lint` and your editor see no types for `@ysocialoss/shared`; run `pnpm shared:build` once.

### Docker

From the monorepo root, because the image also builds `shared`:

```sh
docker build -f web/Dockerfile -t ysocial-web .
docker run -d --name web --network ysocial -p 3000:8080 ysocial-web
```

The image builds the shared library and the frontend and serves it with Caddy on port 8080 as uid 1001. It proxies `/api` and `/auth` to `api:3100`, so put both containers on the same Docker network and give the API container the name or alias `api`. Override `API_UPSTREAM` for another address. The image is meant to run with `--read-only --tmpfs /tmp --cap-drop ALL`.

### Caddy without Docker

```sh
pnpm install --frozen-lockfile
pnpm build
caddy run --config Caddyfile --adapter caddyfile
```

The Caddyfile defaults to plain HTTP on `:8080` with automatic HTTPS off, which is what the container and Kubernetes use (TLS terminates at the ingress). For a standalone host that serves HTTPS itself, set `AUTO_HTTPS=on` and `SITE_ADDRESS` to a domain, point DNS at the host, and open ports 80 and 443. Run Caddy under your service manager and keep its certificate data.

| Variable       | Default          | Purpose                                                                      |
| -------------- | ---------------- | ---------------------------------------------------------------------------- |
| `SITE_ADDRESS` | `:8080`          | Listen address, or a public domain when `AUTO_HTTPS=on`                      |
| `AUTO_HTTPS`   | `off`            | `on` for Caddy-managed certificates on a standalone host                     |
| `API_UPSTREAM` | `127.0.0.1:3100` | API address reachable from Caddy (`api:3100` in the image)                   |
| `WEB_ROOT`     | `dist`           | Build directory. Use an absolute path when Caddy runs from another directory |

Set the API's `APP_ORIGIN` to the public web origin, such as `https://ysocial.cc`, and keep the API port private.

### Checking a deployment

- `/@handle` returns the app HTML
- A built asset returns its file content
- `/auth/me` returns the API response
- An unknown `/api/...` path returns the API's error, not app HTML

## Contributing

Open an issue or a pull request. CI runs on every push and pull request, so run `pnpm lint`, `pnpm typecheck` and `pnpm build` before you push.

## Further reading

- [Local development](https://docs.ysocial.cc/getting-started/local-development)
- [Deployment](https://docs.ysocial.cc/operations/deployment)
- [Error codes](https://docs.ysocial.cc/reference/error-codes)
