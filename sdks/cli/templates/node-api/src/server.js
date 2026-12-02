// Minimal HTTP service that counts page hits in the NEXORA cache and reports errors to NEXORA.
import http from 'node:http';
import { Nexora } from '@nexora/sdk';

const nexora = new Nexora({ apiKey: process.env.NEXORA_API_KEY, baseUrl: process.env.NEXORA_URL ?? 'http://localhost:8080' });

http.createServer(async (req, res) => {
  try {
    const hits = Number((await nexora.cache.get('hits')) ?? 0) + 1;
    await nexora.cache.set('hits', String(hits));
    res.setHeader('Content-Type', 'application/json');
    res.end(JSON.stringify({ hits }));
  } catch (e) {
    nexora.errors.report(e).catch(() => {});
    res.statusCode = 500;
    res.end(JSON.stringify({ error: 'internal' }));
  }
}).listen(Number(process.env.PORT ?? 3000), () => console.log('listening'));
