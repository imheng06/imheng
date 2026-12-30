/** The page that the user opens once after creating the relay. Its button hands the address to the app on the phone. */
export function page(host, taken) {
  const body = taken
    ? '<p>This connection already belongs to a phone. Everything is ready.</p>'
    : `<p>Your private connection is ready. Open this page on your phone and tap the button.</p>
       <a href="intent://relay/${host}#Intent;scheme=screencoach;package=com.imheng.screencoach;end">Connect this phone</a>
       <p class="quiet">Nothing happens? Install Screen Coach first, then tap again.</p>`;
  const html = `<!DOCTYPE html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width">
<title>Screen Coach</title><style>
body{background:#000;color:#fff;font:18px/1.5 system-ui;max-width:32rem;margin:12vh auto;padding:0 24px}
a{display:block;background:#1e7f68;color:#fff;text-align:center;padding:20px;border-radius:40px;font-size:22px;text-decoration:none;margin:32px 0}
.quiet{color:#b5b5b5;font-size:16px}</style><h1>Screen Coach</h1>${body}</html>`;
  return new Response(html, { headers: { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'no-store' } });
}
