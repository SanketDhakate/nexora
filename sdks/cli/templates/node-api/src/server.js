// Minimal HTTP service that counts page hits in the Infralio cache and reports errors to Infralio.
import http from 'node:http';
import { Infralio } from '@infralio/sdk';

const infralio = new Infralio({ apiKey: process.env.INFRALIO_API_KEY, baseUrl: process.env.INFRALIO_URL ?? 'http://localhost:8080' });

http.createServer(async (req, res) => {
  try {
    const hits = Number((await infralio.cache.get('hits')) ?? 0) + 1;
    await infralio.cache.set('hits', String(hits));
    res.setHeader('Content-Type', 'application/json');
    res.end(JSON.stringify({ hits }));
  } catch (e) {
    infralio.errors.report(e).catch(() => {});
    res.statusCode = 500;
    res.end(JSON.stringify({ error: 'internal' }));
  }
}).listen(Number(process.env.PORT ?? 3000), () => console.log('listening'));
