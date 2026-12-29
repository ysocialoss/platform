# ysocial

The monorepo for ysocial. Each folder is a separate project with its own README, build tooling and lockfile.

Full documentation lives at [docs.ysocial.cc](https://docs.ysocial.cc).

| Folder | What it is | Build |
| --- | --- | --- |
| [`api`](./api) | HTTP API (Node 24, TypeScript, Express 5, PostgreSQL via Drizzle) | `pnpm install && pnpm dev` |
| [`web`](./web) | Main web client (React 19, Vite, served by Caddy); builds `../shared` from source | `pnpm install && pnpm dev` |
| [`web-admin`](./web-admin) | Staff dashboard (React, Vite) | `pnpm install && pnpm dev` |
| [`shared`](./shared) | Shared Kotlin Multiplatform core: API client, contracts, auth | `./gradlew build` |
| [`android`](./android) | Android app (Kotlin, Jetpack Compose); builds `../shared` from source | `./gradlew assembleDebug` |
| [`desktop`](./desktop) | Desktop client (Rust) | `cargo build` |
| [`deploy/aspire`](./deploy/aspire) | Local staging environment: the API, web and admin with test accounts, file uploads and voice chats | `aspire run` |

Run commands from inside the project's folder.
