# SDKs and CLI

All clients talk to the data plane (`/data/v1/**`) with a project API key; create one in the console (API Management) or with `nexora keys create`.
Grant only the scopes a client needs — never ship a write-scoped key to a browser. Retry policy (all SDKs): network errors and 502/503 are retried for GET/PUT/DELETE only; 429 honours `Retry-After`; POST is never retried on 5xx, so a failed write is not silently duplicated.
These clients have been tested against mock servers only, not a live backend.

## JavaScript / TypeScript — `sdks/js` (`@nexora/sdk`, Node ≥ 18, zero dependencies, ships `.d.ts`)
```js
import { Nexora, NexoraError } from '@nexora/sdk';
const nx = new Nexora({ apiKey: process.env.NEXORA_API_KEY, baseUrl: 'https://api.example.com' });
await nx.db.insert('orders', { sku: 'a1', qty: 2 });
const { data } = await nx.db.select('orders', { filter: { sku: 'a1' }, limit: 10 });
await nx.cache.set('session:1', 'x', 300);       // cache.get returns null when missing
try { await nx.secrets.get('STRIPE_KEY'); } catch (e) { if (e instanceof NexoraError) console.log(e.status, e.code); }
```
Groups: `db cache storage realtime notifications workflows events errors secrets auth ai`.

## Python — `sdks/python` (`nexora-sdk`, Python ≥ 3.9, standard library only, synchronous)
```python
from nexora import Nexora, NexoraError
nx = Nexora(os.environ["NEXORA_API_KEY"], "https://api.example.com")
nx.db.select("orders", filter={"sku": "a1"}, limit=10)
nx.notifications.send("EMAIL", "a@b.co", template="welcome", vars={"name": "Ada"})
```

## Java — `sdks/java` (`com.nexora:nexora-sdk`, JDK 17+, no dependencies)
```java
Nexora nx = new Nexora(System.getenv("NEXORA_API_KEY"), "https://api.example.com");
Map<String,Object> rows = nx.db.select("orders", Map.of("sku", "a1"), 10);
String v = nx.cache.get("session:1");            // null when missing
```
Responses are `Map`/`List`/`String`/`Long`/`Double`/`Boolean` (built-in JSON codec). Errors: `NexoraException` (`status()`, `code()`, `fieldErrors()`; status 0 = network failure).

## CLI — `sdks/cli` (`nexora`, Node ≥ 18)
```
nexora login --url https://api.example.com --email me@x.com [--totp 123456]   # password via NEXORA_PASSWORD or prompt
nexora use <org-id> <project-id>
nexora keys create ci --scopes database:read,cache:write       # secret shown once
nexora deploy --env <environment-id> --version 1.4.2 --sha $GITHUB_SHA
export NEXORA_API_KEY=nxk_...; nexora cache set greeting hello --ttl 60; nexora storage put docs/a.pdf ./a.pdf
nexora new node-api ./my-app        # templates: node-api, python-api
```
Config is stored in `~/.nexora/config.json` (mode 0600; override dir with `NEXORA_CONFIG_DIR`). It contains refresh tokens and any stored API key. `--json` prints raw JSON.
