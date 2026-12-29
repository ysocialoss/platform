# Local staging environment

> *A complete ysocial test environment on your own PC: the API, web and admin from this checkout, with test accounts, file uploads, voice chats and a mocked NSFW check.*

Built with [Aspire](https://aspire.dev). The [staging broker](../staging-broker) runs many such environments for branches on Kubernetes. This folder starts exactly one, for the code you have checked out.

## Usage

Needs the [Aspire CLI](https://aspire.dev/get-started/install-cli/), Podman or Docker (running), Node 24, pnpm and a JDK (17 or newer).

```sh
cd deploy/aspire
aspire run
```

The first start downloads images and packages and builds `shared`, so it takes a few minutes. The terminal then prints a link to the Aspire dashboard, which shows every part with its logs, links and buttons.

| Address | What it is |
| --- | --- |
| <http://web.ysocial.localhost:3000/staging> | Web client, with a list of test accounts |
| <http://admin.ysocial.localhost:3200> | Staff dashboard, for `admin` and `moderator` |
| <http://localhost:3100> | API |

All test accounts share one generated password. The dashboard shows it as the parameter `persona-password`, and so does this command:

```sh
aspire secret get Parameters:persona-password
```

`Ctrl+C` stops everything. Data and passwords are kept for the next start, and every checkout has its own data. `aspire start` and `aspire stop` do the same in the background.

## File uploads

Images, profile pictures, voice messages and files in direct messages go to a local [RustFS](https://rustfs.com) server, through the same S3 client as in production. `R2_ENDPOINT` points the API there. The API refuses that setting on production origins.

## Voice chats

Voice chats and calls run through a local LiveKit server. To talk to yourself, sign in with a second test account in a private window or another browser.

It only works in browsers on this PC, not from a phone in the same network. Sound travels over TCP, because WSL does not pass UDP from Windows on to containers.

## Push notifications

Push is on. The first start generates a key pair and keeps it in `vapid-keys.json`, which Git ignores. If you delete that file, turn push off and on again in every browser and app.

Messages go through the push service of the browser or of Google, so this needs internet access. The Android app needs an emulator or phone with Google Play services.

## NSFW check

The API re-encodes every image before the check, so the mock cannot decide by file name. You choose the answer with the buttons on `nsfw-mock`:

| Button | Effect | Command |
| --- | --- | --- |
| Allow all images | Every image passes (default) | `allow` |
| Reject next image | One image is refused, then all pass again | `reject-next` |
| Reject all images | Every image is refused | `reject` |
| Fail all checks | The check counts as unavailable, so uploads fail | `fail` |

The same from a terminal: `aspire resource nsfw-mock reject-next`. Refused images appear in the staff dashboard under Flags.

## Reset the test data

Use the button "Reset test data" on `seed`, or `aspire resource seed reset-test-data -- --profile standard`. It replaces the whole database:

| Profile | Content |
| --- | --- |
| `minimal` | Only the test accounts |
| `standard` | Plus 300 posts with replies and likes (default) |
| `bulk` | Plus 10,000 more posts, for performance |
| `compliance` | `standard` plus a restricted and a deleted account |

Also use it when `migrate` fails after you switched to a branch with other migrations.

Uploaded files stay in the storage. To delete everything, stop the environment and remove the two volumes listed by `podman volume ls --filter name=ysocial-staging` (or the same with `docker`).

## Good to know

- Ports 3000, 3100, 3200, 7880 and 7881 must be free, so only one environment runs at a time.
- Web and admin need their own hostnames. On plain `localhost` they would overwrite each other's session.
- `api/.env` still applies to everything the AppHost does not set, such as `KLIPY_API_KEY`.
- After changing Kotlin code in `shared`, start `shared-build` again and reload the page. The API, web and admin pick up changes by themselves.
- The apps run from source without Caddy, so problems with its content security policy do not show up here.
