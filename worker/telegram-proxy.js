// NovaX Telegram proxy (Cloudflare Worker): fetches public channel pages from t.me on the server side
// so the app can read them even where t.me is filtered.   GET /?c=<channel>[&before=<id>]
export default {
  async fetch(request) {
    const u = new URL(request.url);
    const c = u.searchParams.get("c") || "";
    if (!/^[A-Za-z][A-Za-z0-9_]{3,31}$/.test(c)) return new Response("bad channel", { status: 400 });
    const before = u.searchParams.get("before");
    let target = "https://t.me/s/" + c;
    if (before && /^\d+$/.test(before)) target += "?before=" + before;
    const r = await fetch(target, { headers: { "User-Agent": "Mozilla/5.0" }, cf: { cacheTtl: 300 } });
    return new Response(await r.text(), { status: r.status, headers: { "content-type": "text/html; charset=utf-8", "access-control-allow-origin": "*" } });
  },
};
