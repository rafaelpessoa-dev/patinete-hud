const C='hud-v29',F=['./','index.html','manifest.webmanifest','assets/icon.png','assets/icon-192.png','assets/icon-maskable.png','assets/favicon.png','vendor/leaflet.js','vendor/leaflet.css','vendor/images/layers.png','vendor/images/layers-2x.png','vendor/images/marker-icon.png'];
self.addEventListener('install',e=>e.waitUntil(
  caches.open(C)
    .then(c=>Promise.allSettled(F.map(f=>c.add(f))))
    .then(()=>self.skipWaiting())
));
self.addEventListener('activate',e=>e.waitUntil(
  caches.keys()
    .then(k=>Promise.all(k.filter(x=>x.startsWith('hud-')&&x!==C).map(x=>caches.delete(x))))
    .then(()=>self.clients.claim())
));
self.addEventListener('fetch',e=>{
  if(e.request.method!=='GET')return;
  let url;
  try{url=new URL(e.request.url)}catch{return}
  if(url.origin!==self.location.origin)return;
  const caminho=url.pathname.replace(/^.*\//,'');
  const conhecido=F.some(f=>f==='./'?caminho===''||caminho==='index.html':url.pathname.endsWith('/'+f)||url.pathname.endsWith(f));
  if(!conhecido&&e.request.mode!=='navigate')return;
  if(e.request.mode==='navigate'){
    // Rede primeiro, mas sem travar a abertura em rede lenta: cai para o cache.
    e.respondWith((async()=>{
      try{
        const r=await Promise.race([
          fetch(e.request),
          new Promise((_,rej)=>setTimeout(()=>rej(new Error('timeout')),2500))
        ]);
        if(r.status===200){
          const k=r.clone();
          caches.open(C).then(c=>c.put('index.html',k)).catch(()=>{});
        }
        return r;
      }catch{
        return (await caches.match('index.html'))||new Response('',{status:504,statusText:'Offline'});
      }
    })());
    return;
  }
  // Assets conhecidos: cache primeiro, atualiza em segundo plano.
  e.respondWith((async()=>{
    const cache=await caches.open(C);
    const emCache=await cache.match(e.request,{ignoreSearch:true});
    const daRede=fetch(e.request).then(r=>{
      if(r.status===200)cache.put(e.request,r.clone()).catch(()=>{});
      return r;
    }).catch(()=>null);
    if(emCache){e.waitUntil(daRede);return emCache}
    return (await daRede)||new Response('',{status:504,statusText:'Offline'});
  })());
});
