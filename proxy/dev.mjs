// Run the Worker on this Mac for testing (port 8787). Reads keys from .dev.vars; never prints them.
// The Android emulator reaches it at http://10.0.2.2:8787.  Run: node dev.mjs
import { createServer } from "node:http";
import { connect as tlsConnect } from "node:tls";
import { connect as tcpConnect } from "node:net";
import { existsSync, readFileSync } from "node:fs";
import worker from "./src/worker.js";

const vars = existsSync(".dev.vars") ? readFileSync(".dev.vars", "utf8") : "";
const read = (name) => (vars.match(new RegExp(`^${name}=(.+)$`, "m")) || [])[1]?.trim() || undefined;
const env = { CG_API_KEY: read("CG_API_KEY"), RPC_URL: read("RPC_URL") };
const RPC = new URL(env.RPC_URL || "https://api.mainnet-beta.solana.com");

const server = createServer(async (req, res) => {
  const chunks = [];
  for await (const c of req) chunks.push(c);
  const body = chunks.length ? Buffer.concat(chunks) : undefined;
  const r = await worker.fetch(new Request("http://localhost:8787" + req.url, { method: req.method, headers: req.headers, body }), env, null);
  res.writeHead(r.status, Object.fromEntries(r.headers)); res.end(await r.text());
  console.log(r.status, req.method, req.url.split("?")[0]);
});

// Local stand-in for the Worker's WebSocket relay: a plain pipe to the RPC's WebSocket (no method filter here;
// the deployed Worker filters). The key is added on this side, so the app never sees it.
server.on("upgrade", (req, socket, head) => {
  if (req.url.split("?")[0] !== "/rpc") return socket.destroy();
  const port = Number(RPC.port) || (RPC.protocol === "https:" ? 443 : 80);
  const up = RPC.protocol === "https:" ? tlsConnect({ host: RPC.hostname, port, servername: RPC.hostname }) : tcpConnect({ host: RPC.hostname, port });
  up.on("connect", () => {}); up.on("secureConnect", () => {});
  const lines = [`GET ${RPC.pathname}${RPC.search} HTTP/1.1`, `Host: ${RPC.host}`];
  for (const [k, v] of Object.entries(req.headers)) if (!/^(host)$/i.test(k)) lines.push(`${k}: ${v}`);
  up.write(lines.join("\r\n") + "\r\n\r\n");
  if (head?.length) up.write(head);
  up.pipe(socket); socket.pipe(up);
  const end = () => { socket.destroy(); up.destroy(); };
  up.on("error", end); socket.on("error", end);
  console.log("ws /rpc open");
});

server.listen(8787, () => console.log(`proxy on :8787 (data: ${env.CG_API_KEY ? "coingecko" : "geckoterminal"}, rpc: ${env.RPC_URL ? "private" : "public"})`));
