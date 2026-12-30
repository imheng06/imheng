# The relay in Cloudflare's own runtime, for the tests.
using Workerd = import "/workerd/workerd.capnp";

const config :Workerd.Config = (
  services = [(name = "relay", worker = .relay)],
  sockets = [(name = "http", address = "127.0.0.1:8799", http = (), service = "relay")],
);

const relay :Workerd.Worker = (
  modules = [
    (name = "index.js", esModule = embed "../src/index.js"),
    (name = "page.js", esModule = embed "../src/page.js"),
    (name = "tools.js", esModule = embed "../src/tools.js"),
  ],
  compatibilityDate = "2026-12-01",
  durableObjectNamespaces = [(className = "Phone", uniqueKey = "phone", enableSql = true)],
  durableObjectStorage = (inMemory = void),
  bindings = [(name = "PHONE", durableObjectNamespace = "Phone")],
);
