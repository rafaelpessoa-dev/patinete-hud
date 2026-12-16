// Street HUD Racing — sincronização na nuvem (Cloudflare KV, plano gratuito).
// Os dados ficam numa chave derivada do código de sincronização do aparelho.
async function chave(codigo) {
  const buf = await crypto.subtle.digest('SHA-256', new TextEncoder().encode('hud:' + codigo));
  return 'dados:' + [...new Uint8Array(buf)].map(b => b.toString(16).padStart(2, '0')).join('');
}
const json = (obj, status = 200) =>
  new Response(JSON.stringify(obj), { status, headers: { 'content-type': 'application/json' } });

export default {
  async fetch(req, env) {
    const url = new URL(req.url);
    const cors = { 'access-control-allow-origin': 'https://SEU-SITE.example',
      'access-control-allow-headers': 'content-type,x-sync-code',
      'access-control-allow-methods': 'GET,PUT,OPTIONS' };
    if (req.method === 'OPTIONS') return new Response(null, { headers: cors });
    const responder = r => { const h = new Headers(r.headers); for (const [k,v] of Object.entries(cors)) h.set(k,v);
      return new Response(r.body, { status: r.status, headers: h }); };
    if (!url.pathname.startsWith('/api/')) return responder(json({ erro: 'rota desconhecida' }, 404));
    if (url.pathname === '/api/ping') return responder(json({ ok: true, kv: !!env.DADOS }));
    if (url.pathname !== '/api/sync') return responder(json({ erro: 'rota desconhecida' }, 404));
    const codigo = req.headers.get('x-sync-code') || '';
    if (!/^[a-z0-9-]{16,80}$/i.test(codigo)) return responder(json({ erro: 'codigo invalido' }, 400));
    if (!env.DADOS) return responder(json({ erro: 'kv nao configurado' }, 500));
    const k = await chave(codigo);
    if (req.method === 'GET') {
      const v = await env.DADOS.get(k);
      return responder(json(v ? JSON.parse(v) : null));
    }
    if (req.method === 'PUT') {
      const corpo = await req.text();
      if (corpo.length > 2000000) return responder(json({ erro: 'grande demais' }, 413));
      const dados = JSON.parse(corpo);
      const atual = JSON.parse((await env.DADOS.get(k)) || 'null');
      // Odômetro total nunca anda para trás na nuvem.
      if (atual && atual.odo && dados.odo && atual.odo.km > dados.odo.km) dados.odo = atual.odo;
      // Sessões: une as dos dois lados (por id), mais recentes primeiro, máx. 10.
      if (atual && Array.isArray(atual.sessoes)) {
        const ids = new Set((dados.sessoes || []).map(s => s && s.id));
        dados.sessoes = [...(dados.sessoes || []), ...atual.sessoes.filter(s => s && !ids.has(s.id))]
          .sort((a, b) => b.inicio - a.inicio).slice(0, 10);
      }
      dados.salvoEm = Date.now();
      await env.DADOS.put(k, JSON.stringify(dados));
      return responder(json({ ok: true, salvoEm: dados.salvoEm }));
    }
    return responder(json({ erro: 'metodo nao suportado' }, 405));
  },
};
