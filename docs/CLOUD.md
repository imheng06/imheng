# Your cloud, ChatGPT and Claude

```
             Jarvis Note on your phone  (the main copy, works offline)
                        |  sync, only if you switch it on
              your own small server  (one database, on your Cloudflare account)
                        |
              +---------+---------+
          ChatGPT               Claude
```

There is one copy in the cloud and everybody uses that one. If ChatGPT changes a note, Claude and the phone see
the change, and the other way round. It keeps working while the phone is off.

Everything here is optional. Without it Jarvis Note never uses the internet for your notes.

## 1. Put the server on your Cloudflare account

You need a free account at <https://dash.cloudflare.com/sign-up>. Then use one of these ways.

**A. With a button (no commands).**

The button works once the `cloud` folder is on the main branch.

[![Deploy to Cloudflare](https://deploy.workers.cloudflare.com/button)](https://deploy.workers.cloudflare.com/?url=https://github.com/imheng06/imheng/tree/main/cloud)

1. Tap the button, sign in and connect GitHub when asked. Cloudflare makes its own copy of the `cloud` folder.
2. For `SETUP_CODE` type a long random text of at least 16 characters and keep it for step 2 below. The server
   refuses to work with a shorter one.
3. Deploy. At the end Cloudflare shows an address such as `mynotes-cloud.your-name.workers.dev`.

**B. On a computer.** Needs Node.js 22.

```
cd cloud
npm ci
npx wrangler login
npx wrangler secret put SETUP_CODE      # at least 16 characters
npx wrangler deploy
```

**C. Let Claude do it** through the Cloudflare connector, after you agreed to it in the chat.

## 2. Connect the phone

Jarvis Note > Settings > Cloud account: type the address, then the setup code, then choose a password with at least
10 characters. The setup code works only for creating the account; a second account is impossible.

Private notes go up encrypted with your password for private notes. The server never gets that password.

## 3. Connect ChatGPT

1. In Jarvis Note: Settings > ChatGPT and Claude > Allow access. The screen shows an address that ends in `/mcp`.
2. In ChatGPT on a computer open <https://chatgpt.com/plugins>, tap **+**, then **Add custom MCP server**.
3. Name it MyNotes and paste the address. Sign-in method: OAuth. Confirm the warning and choose **Create as a plugin**.
4. A page of your own server opens. In Jarvis Note tap **Show a code** and type it there. Choose reading only, or
   reading and changing.
5. Install the plugin. In a chat type `@MyNotes` and ask: "Find my notes about marketing."

**Which ChatGPT plan?** This is not clear, and it could not be tried with your account. OpenAI's
[help page](https://help.openai.com/en/articles/12584461-developer-mode-and-mcp-apps-in-chatgpt) lists full
custom servers for Business, Enterprise and Edu, on the web only; Free, Go, Plus and Pro are not named. If you do not see
"Add custom MCP server", your plan does not have it. Then use Claude, or the questions inside Jarvis Note.

## 4. Connect Claude

1. Open <https://claude.ai/customize/connectors>, choose Add > Add custom connector, and paste the same address.
   [All plans](https://claude.com/docs/connectors/custom/remote-mcp) can do this; Free allows one custom connector.
2. Tap Connect. The page of your server opens; type the code from Jarvis Note as above.
3. Ask: "Create a note about my business strategy in MyNotes."

Claude Code: `claude mcp add --transport http mynotes https://YOUR-ADDRESS/mcp`, then `/mcp` to sign in.

## What they can and cannot do

| They can | They cannot |
|---|---|
| search notes, folders, tags, text in pictures, PDFs and recordings | see private notes, notes in Trash, or folders you hid |
| read notes, whole folders, long transcripts, all open tasks | delete anything for good |
| find duplicates and similar notes | change notes if you allowed only reading |
| create and edit notes, tick and add checklist lines | change more than 10 notes at once without your yes on the phone |
| create, rename and move folders; move, tag, pin and archive notes | overwrite text that is newer than what they read |
| move notes to Trash (30 days) | see more than the folders you chose for that connection |

- **Large changes** wait: more than 10 notes in one request, or more than 30 different notes within ten minutes.
  Jarvis Note shows a card on the first screen, and nothing changes before you tap Allow. New notes do not count.
- **Activity** (Settings > ChatGPT and Claude) lists every search, reading and change with the name of the AI and
  the time. Tap an entry to open the note, or Undo to put back what was there. The menu of a note shows what was
  done in that note.
- **Disconnect** ends a connection at once. Logins expire after an hour and are renewed until you disconnect.
- What ChatGPT or Claude read is sent to OpenAI or Anthropic. That is how they can answer.

## The assistant inside Jarvis Note

"Ask your notes", "Picture to note" and "Summary and next steps" use Workers AI on the same Cloudflare account.
They are off until you agree in the app, and never get private notes or hidden folders. Cloudflare says it
[does not keep or train on](https://developers.cloudflare.com/workers-ai/platform/data-usage/) what you send.

`AI_MODEL` chooses another model. `AI_DAILY_LIMIT` is the number of requests a day.

## What it costs

Prices as read in December 2026. They can change, so look at the linked pages.

| | Free | When you need more |
|---|---|---|
| Server, sync and storage: [Durable Objects](https://developers.cloudflare.com/durable-objects/platform/pricing/) | [1 GB](https://developers.cloudflare.com/durable-objects/platform/limits/) for this server, 5 million rows read and 100,000 rows written a day | Workers Paid, from 5 US dollars a month: up to 10 GB; above 5 GB each GB costs 0.20 dollars a month |
| Assistant in the app: [Workers AI](https://developers.cloudflare.com/workers-ai/platform/pricing/) | 10,000 "neurons" a day; one question took about 3 in a test | 0.011 dollars per 1,000 neurons, only on Workers Paid |
| ChatGPT and Claude | nothing extra from Jarvis Note | the subscription you already have |

On the free plan a limit means an error until the next day (00:00 UTC), not a bill. Notes on the phone keep
working and are sent later. Of the 1 GB, files may use 800 MB, so that notes always have room; Jarvis Note says when
that is full. A few thousand notes with some pictures fit easily, many videos do not. On the paid plan set the
variable `STORAGE_MB` to, for example, 9000.

## Why Cloudflare

| | Cloudflare (chosen) | Supabase | Firebase |
|---|---|---|---|
| Free storage | 1 GB for notes and files together | [500 MB database, 1 GB files](https://supabase.com/pricing) | [1 GiB database](https://firebase.google.com/pricing); files have their own limits |
| Paid plan | from 5 dollars a month | from 25 dollars a month | pay for use, needs a payment card |
| Not used for a while | keeps running | free projects are paused after a week | keeps running |
| Who can run ChatGPT's connection (MCP) | the same server | a second service is needed | a second service, on the paid plan |
| Your data | in your account, one database for one person | in your account | in your account, next to Google's other services |
| To look after | nothing; one small program without other packages | database updates and rules | rules, and a Google library in the app |

The pause after a week is what ruled out Supabase: the connection to ChatGPT would stop after a holiday. Firebase
would put a Google library into the app. The cost of Cloudflare is that this server is written for Jarvis Note, so
there is no ready-made admin page for the notes.

## Security

- Addresses are HTTPS only. The phone sends a key made from your password (PBKDF2, 600,000 rounds), never the password.
- ChatGPT and Claude use OAuth 2.1 with PKCE. Only the official addresses of ChatGPT and Claude, and programs on
  your own computer, can receive a login. Every request is checked on the server.
- After 20 attempts to sign in within ten minutes, everybody has to wait.
- The server writes no logs. There is no key or password in the app or in this repository.
- Cloudflare can technically read notes that are not private, as with any cloud that ChatGPT can search. Lock
  what nobody should ever read. Cloudflare also keeps a recovery history of the database for up to 30 days, so
  a note that was readable before you locked it may still be in that history.

## Moving away, or starting again

Settings > Cloud account > Delete the cloud copy removes everything on the server; the phone keeps its notes.
To remove the server as well, delete the Worker `mynotes-cloud` in the Cloudflare dashboard. To update it, deploy
again; the database is kept.

## For developers

```
cd cloud && npm ci && npm test                       # all server tests, on a local server
npx wrangler dev --config test/wrangler.jsonc --port 8792 --var SETUP_CODE:test-setup-code-1234
./gradlew :app:testDebugUnitTest -Pcloud.url=http://127.0.0.1:8792    # also runs the app's sync and assistant tests
node test/connect.mjs https://YOUR-ADDRESS 12345678   # signs in like ChatGPT does; 12345678 is the code from the app
```

`test/wrangler.jsonc` uses a stand-in for the AI, so tests cost nothing. The real model was tried separately.
