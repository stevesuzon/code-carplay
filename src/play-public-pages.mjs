const support = 'appli.suzon@gmail.com';
const template = (title, body) => `<!doctype html><html lang="fr"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1"><title>${title} · Couteau Suisse</title>
<style>body{margin:0;background:#111719;color:#f6f7f6;font:17px/1.6 system-ui}main{max-width:680px;margin:auto;padding:28px 18px 56px}
a{color:#ffd196}h1{line-height:1.16}h2{font-size:1.2rem}button{font:700 1rem system-ui;min-height:44px;padding:10px 16px;
background:#934747;color:#fff;border:1px solid #e4baba;border-radius:8px}button:disabled{opacity:.55}
label{display:flex;align-items:baseline;gap:8px;margin:12px 0}nav{margin-bottom:20px}</style></head>
<body><main><nav><a href="/">← Couteau Suisse</a></nav><h1>${title}</h1>${body}</main></body></html>`;

function page(req, title, body) {
  return new Response(req.method === 'HEAD' ? null : template(title, body), {
    headers: {'cache-control':'private, no-store', 'content-type':'text/html;charset=utf-8',
      'referrer-policy':'no-referrer', 'x-content-type-options':'nosniff'},
  });
}

export function privacyPage(req) {
  return page(req, 'Confidentialité', `
<p>Cette page explique l’usage des données par Couteau Suisse, éditée par Steve Suzon. Pour toute question ou demande concernant vos données, écrivez à <a href="mailto:${support}">${support}</a>.</p>
<h2>Compte et accès</h2>
<p>Votre nom, votre prénom, votre adresse e-mail et l’identifiant de votre appareil servent à confirmer votre compte, gérer votre accès et le retrouver. Couteau Suisse utilise aussi les informations de paiement nécessaires pour attribuer les jours d’accès et gérer l’assistance ou les remboursements. Les données de carte sont traitées par le service de paiement utilisé pour l’achat.</p>
<h2>Position, photos et micro</h2>
<p>La position sert à afficher les marchés autour de vous, proposer un rappel à proximité et situer une fiche que vous choisissez d’envoyer. Une fiche envoyée pour validation comprend les données que vous avez renseignées et, si vous envoyez une photo, la photo correspondante. Une fiche approuvée peut apparaître dans le catalogue. Le micro sert aux fonctions vocales que vous lancez. Vous pouvez gérer ces autorisations dans les réglages de votre appareil et de l’application.</p>
<h2>Autres données et services</h2>
<p>Selon les fonctions utilisées, l’application traite les informations saisies dans les fiches, les devis ou les documents, les préférences et les informations nécessaires aux notifications, aux invitations et à l’assistance. Cloudflare intervient pour l’hébergement et certaines fonctions en ligne. Brevo intervient pour des e-mails de confirmation ou de récupération. Le service de paiement peut être Stripe ou Google Play, selon le canal d’achat. Les recherches d’adresses et itinéraires peuvent utiliser des services cartographiques, et l’adresse du trajet est transmise à l’application GPS que vous choisissez d’ouvrir.</p>
<h2>Effacer votre compte</h2>
<p>Vous pouvez effacer votre compte depuis <strong>Réglages → Mon compte</strong> ou depuis notre <a href="/suppression-compte.html">page de suppression</a>. La suppression efface l’accès au compte et les données associées en dehors des informations conservées lorsque la loi l’exige. Une contribution approuvée peut rester dans le catalogue en tant qu’information de marché, sans accès à votre compte. Pour une demande concernant une contribution ou pour exercer un autre droit relatif à vos données, contactez-nous par e-mail.</p>
`);
}

export async function deletionPage(req, env, readCookie) {
  const ticket = await readCookie(req,env);
  const contact = `<p>Si vous ne pouvez plus accéder à votre compte, <a href="mailto:${support}?subject=Suppression%20de%20mon%20compte%20Couteau%20Suisse">contactez-nous par e-mail</a> en indiquant l’adresse e-mail de votre compte.</p>`;
  if (!ticket) return page(req, 'Effacer mon compte', `
<p>Connectez-vous à Couteau Suisse avec l’adresse de votre compte. Dans <strong>Réglages → Mon compte</strong>, choisissez <strong>Effacer mon compte</strong>, ou revenez ensuite sur cette page.</p>
<p><a href="/">Se connecter à Couteau Suisse</a></p>${contact}`);
  const email = JSON.stringify(ticket.email).replaceAll('<','\\u003c');
  return page(req, 'Effacer mon compte', `
<p>La suppression est définitive. Vous perdrez votre compte et les jours d’accès restants.</p>
<form id="erase"><label><input id="confirm" type="checkbox" required> Je confirme que je souhaite effacer mon compte et ses données.</label>
<button type="submit">Effacer mon compte</button></form>
<p id="status" role="status"></p>${contact}
<script>
const form=document.getElementById('erase'),status=document.getElementById('status'),button=form.querySelector('button');
form.onsubmit=async event=>{
 event.preventDefault();
 if(button.disabled)return;
 button.disabled=true;status.textContent='Suppression en cours…';
 try{
  const result=await fetch('/api/account/self-erase',{method:'POST',headers:{'content-type':'application/json'},
    body:JSON.stringify({confirm:true,email:${email}}),cache:'no-store'});
  const data=await result.json();
  if(!result.ok||!data.deleted)throw Error();
  localStorage.clear();sessionStorage.clear();
  form.remove();status.textContent='Votre compte a été effacé.';
 }catch{status.textContent='Suppression impossible. Reconnectez-vous ou contactez-nous.';button.disabled=false;}
};
</script>`);
}

export function androidPaymentPage(req, response, enabled) {
  if (!response.ok || !response.headers.get('content-type')?.includes('text/html') ||
      !req.headers.get('user-agent')?.includes('CouteauSuisseGooglePlay/1')) return response;
  const purchase = enabled
    ? '<a href="/android/achat" style="display:block;margin:16px 0;padding:14px;border:1px solid #bd792e;border-radius:10px;background:#a44100;color:white;text-align:center;font-weight:800">Acheter 365 jours avec Google Play</a>'
    : '<p role="status">L’achat Google Play est indisponible pour le moment.</p>';
  const transformed = new HTMLRewriter()
    .on('#offer', {element(el) {el.replace('<section><h2>365 jours d’accès</h2><p>Paiement unique, sans renouvellement automatique.</p>'+purchase+'</section>', {html:true});}})
    .on('script[src]', {element(el) {if (el.getAttribute('src')?.startsWith('/stripe-payment')) el.remove();}})
    .transform(response);
  const headers = new Headers(transformed.headers);
  headers.set('cache-control','private, no-store');
  headers.append('vary','User-Agent');
  return new Response(transformed.body, {status:transformed.status, headers});
}
