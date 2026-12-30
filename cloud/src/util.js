const enc = new TextEncoder();
const b64u = (b) => btoa(String.fromCharCode(...new Uint8Array(b))).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
export const unb64u = (s) => Uint8Array.from(atob(s.replace(/-/g, "+").replace(/_/g, "/")), (c) => c.charCodeAt(0));
export const text64 = (s) => b64u(enc.encode(s));
export const sha256 = async (s) => b64u(await crypto.subtle.digest("SHA-256", enc.encode(s)));
export const random = () => b64u(crypto.getRandomValues(new Uint8Array(32)));

/** Hashing first makes the comparison independent of where two values differ. */
export async function same(a, b) {
  const [x, y] = await Promise.all([a, b].map((s) => crypto.subtle.digest("SHA-256", enc.encode(s))));
  return crypto.subtle.timingSafeEqual(x, y);
}
export async function hmac(key, s) {
  const k = await crypto.subtle.importKey("raw", enc.encode(key), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  return b64u(await crypto.subtle.sign("HMAC", k, enc.encode(s)));
}

export const json = (o, status = 200, headers = {}) => new Response(JSON.stringify(o), { status, headers: { "content-type": "application/json", "cache-control": "no-store", ...headers } });

/** A refusal with words for the user, or for the AI. */
export class Refused extends Error {
  constructor(message, status = 400, code = "refused") { super(message); this.status = status; this.code = code; }
}
