import { connect } from "cloudflare:sockets";

function hex(bytes) {
  return [...bytes].map((b) => b.toString(16).padStart(2, "0")).join("");
}

function parseVless(data, expectedUuid) {
  if (data.length < 24) throw new Error("short VLESS header");
  const version = data[0];
  const supplied = hex(data.subarray(1, 17));
  const expected = expectedUuid.replaceAll("-", "").toLowerCase();
  if (supplied !== expected) throw new Error("unauthorized");
  let i = 18 + data[17];
  if (i + 4 > data.length) throw new Error("invalid VLESS header");
  const command = data[i++];
  if (command !== 1) throw new Error("only TCP is supported");
  const port = (data[i++] << 8) | data[i++];
  const type = data[i++];
  let host;
  if (type === 1) {
    if (i + 4 > data.length) throw new Error("invalid IPv4");
    host = [...data.subarray(i, i + 4)].join(".");
    i += 4;
  } else if (type === 2) {
    const n = data[i++];
    if (i + n > data.length) throw new Error("invalid domain");
    host = new TextDecoder().decode(data.subarray(i, i + n));
    i += n;
  } else if (type === 3) {
    if (i + 16 > data.length) throw new Error("invalid IPv6");
    const parts = [];
    for (let j = 0; j < 16; j += 2) parts.push(((data[i + j] << 8) | data[i + j + 1]).toString(16));
    host = parts.join(":");
    i += 16;
  } else {
    throw new Error("unsupported address type");
  }
  if (!host || !port) throw new Error("invalid destination");
  return { version, host, port, payload: data.subarray(i) };
}

async function handleVless(request, env) {
  if (request.headers.get("Upgrade")?.toLowerCase() !== "websocket") {
    return new Response("WebSocket upgrade required", { status: 426 });
  }
  const pair = new WebSocketPair();
  const [client, server] = Object.values(pair);
  server.accept();
  server.binaryType = "arraybuffer";

  let upstream;
  let writer;
  let reader;
  let initialized = false;
  let messageQueue = Promise.resolve();

  const closeUpstream = async () => {
    try { await writer?.close(); } catch {}
    try { await upstream?.close(); } catch {}
  };

  server.addEventListener("message", (event) => {
    messageQueue = messageQueue.then(async () => {
      const bytes = event.data instanceof ArrayBuffer
        ? new Uint8Array(event.data)
        : event.data instanceof Blob
          ? new Uint8Array(await event.data.arrayBuffer())
          : null;
      if (!bytes) throw new Error("binary frames only");

      if (!initialized) {
        const requestData = parseVless(bytes, env.VLESS_UUID);
        upstream = connect(
          { hostname: requestData.host, port: requestData.port },
          { allowHalfOpen: true },
        );
        await upstream.opened;
        writer = upstream.writable.getWriter();
        reader = upstream.readable.getReader();
        initialized = true;
        server.send(new Uint8Array([requestData.version, 0]));
        if (requestData.payload.length) await writer.write(requestData.payload);

        (async () => {
          try {
            while (true) {
              const { value, done } = await reader.read();
              if (done) break;
              if (server.readyState === WebSocket.OPEN) server.send(value);
            }
          } catch {
            // The peer may have closed while the TCP stream was draining.
          } finally {
            try { server.close(1000, "upstream closed"); } catch {}
            await closeUpstream();
          }
        })();
      } else if (writer) {
        await writer.write(bytes);
      }
    }).catch(() => {
      try { server.close(1008, "proxy connection failed"); } catch {}
      closeUpstream();
    });
  });

  server.addEventListener("close", () => { closeUpstream(); });
  server.addEventListener("error", () => { closeUpstream(); });
  return new Response(null, { status: 101, webSocket: client });
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname === "/config") {
      if (!env.CONFIG_KEY || request.headers.get("Authorization") !== `Bearer ${env.CONFIG_KEY}`) {
        return new Response("Unauthorized", { status: 401 });
      }
      if (!env.VLESS_UUID) return new Response("VLESS_UUID secret is missing", { status: 500 });
      const host = url.hostname;
      const link = `vless://${env.VLESS_UUID}@${host}:443?encryption=none&security=tls&sni=${host}&type=ws&host=${host}&path=%2Fvless#NovaX-Cloudflare-Worker`;
      return new Response(link, {
        headers: { "content-type": "text/plain; charset=utf-8", "cache-control": "no-store" },
      });
    }
    if (url.pathname !== "/vless") {
      return new Response("NovaX Cloudflare Worker is running. The protected /config endpoint returns your client link.");
    }
    if (!env.VLESS_UUID || !/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(env.VLESS_UUID)) {
      return new Response("VLESS_UUID secret must be a UUID v4", { status: 500 });
    }
    return handleVless(request, env);
  },
};
