# Claude Integration

Off by default. The app is complete without it.

## How it works

```
MyNotes on the phone ──outgoing connection──▶ your relay (Cloudflare Worker) ◀──HTTPS── Claude
```

Claude can only talk to servers with a public address, and a phone does not have one. The relay in `relay/`
is a small program in **your own** Cloudflare account that passes requests on. It stores login tokens (as
hashes) but no notes, and logs nothing. Note text passes through its memory while a request is answered.

What Claude reads is sent to Anthropic, like anything you type into Claude.

The phone decides about every single request: main switch, connection still allowed, read permission, write
permission. Private notes and folders hidden from Claude do not exist for it. Changes are listed in the
activity log and can be undone. Revoking takes effect at once.

## Setting it up (once)

1. Install Node.js 20 or newer on a computer, then in `relay/`:
   ```
   npm install
   npx wrangler login
   npx wrangler deploy
   node -e "console.log(require('crypto').randomBytes(32).toString('hex'))"
   npx wrangler secret put RELAY_KEY        # paste the key from the line above
   ```
   Deploying prints an address such as `https://mynotes-relay.<you>.workers.dev`.
2. The **connection code** is that address, `#`, and the key: `https://mynotes-relay.<you>.workers.dev#<key>`.
   Treat it like a password. In MyNotes: Settings > Claude Integration, paste it, save.
3. Turn Claude Integration on. Choose whether Claude may read and may change notes. (Changing is off at first.)
4. In Claude, on a computer or in the browser: Settings > Connectors > Add custom connector. Paste the address
   shown in MyNotes (it ends in `/mcp`) and select Connect.
5. A page asks for a code. In MyNotes tap **Show a code** and type its 8 digits. It is valid for 5 minutes.

Claude's menus and which plans allow custom connectors can change; Claude's help pages have the current steps.

Then ask, for example: "Find my notes about marketing", "Summarize my notes for the MK310 exam", "Create a
note from this", "Add this to my existing note", "Make a study folder and move these notes into it".

The phone must be on and connected. While the switch is on, Android shows a small permanent notification. If
the phone stops the connection to save battery, open MyNotes, and allow background use in the phone's battery settings.

## Turning it off

- Switch off: Claude is disconnected at once.
- Revoke: that one connection never works again.
- To remove everything: *Remove relay from this phone*, `npx wrangler delete`, and remove the connector in Claude.

## Testing it

`cd relay && npm test` checks login, permissions, revoking and misuse. The app and Claude together:

```
cd relay && npm run dev
./gradlew :app:testDebugUnitTest --tests '*RelayTest' -Prelay.url=http://127.0.0.1:8787 \
    -Prelay.key=local-test-key-local-test-key-local-test-key -Prelay.claude=1
```
`relay.claude` needs Claude Code installed and logged in.
