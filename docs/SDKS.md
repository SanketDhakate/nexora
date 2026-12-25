# Infralio SDKs and CLI

All clients talk to the data plane (`/data/v1/**`) with a project API key. Create one in the console or with `infralio keys create`.
Grant only the scopes a client needs — never ship a write-scoped key to a browser. Retry policy (all SDKs): network errors and 502/503 are retried for GET/PUT/DELETE only; 429 honours `Retry-After`; POST is never retried on 5xx, so a failed write is not silently duplicated.
These clients have been tested against mock servers only, not a live backend.

## JavaScript / TypeScript — `sdks/js` (`@infralio/sdk`, Node ≥ 18, zero dependencies, ships `.d.ts`)
```js
import { Infralio, InfralioError } from '@infralio/sdk';
const nx = new Infralio({ apiKey: process.env.INFRALIO_API_KEY, baseUrl: 'https://api.example.com' });
await nx.db.insert('orders', { sku: 'a1', qty: 2 });
const { data } = await nx.db.select('orders', { filter: { sku: 'a1' }, limit: 10 });
await nx.cache.set('session:1', 'x', 300);       // cache.get returns null when missing
try { await nx.secrets.get('STRIPE_KEY'); } catch (e) { if (e instanceof InfralioError) console.log(e.status, e.code); }
```
Groups: `db cache storage realtime notifications workflows events errors secrets auth ai`.

## Python — `sdks/python` (`infralio-sdk`, Python ≥ 3.9, standard library only, synchronous)
```python
from infralio import Infralio, InfralioError
nx = Infralio(os.environ["INFRALIO_API_KEY"], "https://api.example.com")
nx.db.select("orders", filter={"sku": "a1"}, limit=10)
nx.notifications.send("EMAIL", "a@b.co", template="welcome", vars={"name": "Ada"})
```

## Java — `sdks/java` (`com.infralio:infralio-sdk`, JDK 17+, no dependencies)
```java
Infralio nx = new Infralio(System.getenv("INFRALIO_API_KEY"), "https://api.example.com");
Map<String,Object> rows = nx.db.select("orders", Map.of("sku", "a1"), 10);
String v = nx.cache.get("session:1");            // null when missing
```
Responses are `Map`/`List`/`String`/`Long`/`Double`/`Boolean` (built-in JSON codec). Errors: `InfralioException` (`status()`, `code()`, `fieldErrors()`; status 0 = network failure).

## CLI — `sdks/cli` (`infralio`, Node ≥ 18)
```
infralio login --url https://api.example.com --email me@x.com [--totp 123456]   # password via INFRALIO_PASSWORD or prompt
infralio use <org-id> <project-id>
infralio keys create ci --scopes database:read,cache:write       # secret shown once
infralio deploy --env <environment-id> --version 1.4.2 --sha $GITHUB_SHA
export INFRALIO_API_KEY=nxk_...; infralio cache set greeting hello --ttl 60; infralio storage put docs/a.pdf ./a.pdf
infralio new node-api ./my-app        # templates: node-api, python-api
```
Config is stored in `~/.infralio/config.json` (mode 0600; override dir with `INFRALIO_CONFIG_DIR`). It contains refresh tokens and any stored API key. `--json` prints raw JSON.
