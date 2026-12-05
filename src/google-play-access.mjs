import {accessDays, annualAccessProduct, googlePlayPurchases} from './google-play-purchase.mjs';

export const playPackage = 'com.stevesuzon.couteausuisse';
const oauthUrl = 'https://oauth2.googleapis.com/token';
const json = (body, status = 200) => Response.json(body, {status, headers: {'cache-control': 'private, no-store'}});
const fail = (error, status) => json({ok: false, error}, status);
const encoder = new TextEncoder();
const encode = value => btoa(String.fromCharCode(...value)).replaceAll('+', '-').replaceAll('/', '_').replace(/=+$/, '');
const hex = bytes => [...new Uint8Array(bytes)].map(value => value.toString(16).padStart(2, '0')).join('');

const schema = `CREATE TABLE IF NOT EXISTS cs_play_receipts (
  receipt TEXT PRIMARY KEY, account_id TEXT NOT NULL, order_id TEXT, subscription_id INTEGER NOT NULL,
  credited_at INTEGER NOT NULL
)`;
let oauthPromise;
let oauthUntil = 0;
let oauthIdentity;

async function playAccessToken(raw) {
  const identity = JSON.parse(raw);
  if (!identity.client_email || !identity.private_key) throw Error('Google service account is incomplete');
  if (oauthIdentity === raw && oauthPromise && oauthUntil > Date.now() + 60000) return oauthPromise;
  const now = Math.floor(Date.now() / 1000);
  oauthIdentity = raw;
  oauthUntil = (now + 3300) * 1000;
  const loading = (async () => {
    const payload = {
      iss: identity.client_email, aud: oauthUrl, iat: now, exp: now + 3600,
      scope: 'https://www.googleapis.com/auth/androidpublisher',
    };
    const unsigned = encode(encoder.encode('{"alg":"RS256","typ":"JWT"}')) + '.' + encode(encoder.encode(JSON.stringify(payload)));
    const pem = identity.private_key.replace(/-----[^-]+-----|\s+/g, '');
    const key = await crypto.subtle.importKey('pkcs8', Uint8Array.from(atob(pem), x => x.charCodeAt(0)),
      {name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256'}, false, ['sign']);
    const signature = await crypto.subtle.sign('RSASSA-PKCS1-v1_5', key, encoder.encode(unsigned));
    const reply = await fetch(oauthUrl, {
      method: 'POST', redirect: 'error', signal: AbortSignal.timeout(10000),
      body: new URLSearchParams({grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer',
        assertion: unsigned + '.' + encode(new Uint8Array(signature))}),
    });
    if (!reply.ok) throw Error('Google OAuth failed');
    const result = await reply.json();
    if (!result.access_token) throw Error('Google OAuth token missing');
    return result.access_token;
  })();
  oauthPromise = loading;
  try {
    return await loading;
  } catch (error) {
    if (oauthPromise === loading) oauthUntil = 0;
    throw error;
  }
}

async function accountKey(secret, account) {
  const key = await crypto.subtle.importKey('raw', encoder.encode(secret), {name: 'HMAC', hash: 'SHA-256'}, false, ['sign']);
  return hex(await crypto.subtle.sign('HMAC', key, encoder.encode(account.email.toLowerCase() + '|' + account.created_at)));
}

const activeLife = `SELECT 1 FROM subscriptions WHERE recovery_email_mask=? COLLATE NOCASE AND active=1 AND lifetime=1`;

export function creditPlayStatements(db, {receipt, orderId, account, accountId, device, now}) {
  const email = account.email;
  const codeHash = 'play:' + receipt;
  const insert = db.prepare(`INSERT OR IGNORE INTO subscriptions(code_hash,expires_at,active,lifetime,phone_device,
    recovery_email_mask,account_first_name,account_last_name,account_updated_at,duration_days,redeemed_at)
  SELECT ?,strftime('%Y-%m-%dT%H:%M:%fZ',MAX(julianday('now'),COALESCE(
      (SELECT MAX(julianday(expires_at)) FROM subscriptions WHERE active=1 AND recovery_email_mask=? COLLATE NOCASE),0)),?),
    1,0,?,?,?,?,?,?,?
  WHERE EXISTS (SELECT 1 FROM app_identities WHERE email=? COLLATE NOCASE AND created_at=? AND email_verified_at>0 AND email_verified_device_id=?)
    AND NOT EXISTS (${activeLife})
    AND NOT EXISTS (SELECT 1 FROM cs_play_receipts WHERE receipt=?)`).bind(codeHash,email,'+'+accessDays+' days',
    device,email,account.first_name,account.last_name,now,accessDays,now,email,account.created_at,device,email,receipt);
  const mark = db.prepare(`INSERT OR IGNORE INTO cs_play_receipts(receipt,account_id,order_id,subscription_id,credited_at)
    SELECT ?,?,?,id,? FROM subscriptions WHERE code_hash=? AND changes()=1`)
    .bind(receipt,accountId,orderId,now,codeHash);
  const read = db.prepare('SELECT account_id FROM cs_play_receipts WHERE receipt=?').bind(receipt);
  return [insert, mark, read];
}

export async function playAccess(request, env, readCookie) {
  if (request.method !== 'POST' || request.headers.get('origin') !== new URL(request.url).origin ||
      !request.headers.get('content-type')?.startsWith('application/json')) return fail('REQUETE_INVALIDE', 403);
  if (env.GOOGLE_PLAY_ENABLED !== '1' || !env.GOOGLE_PLAY_ACCOUNT_SECRET || !env.GOOGLE_PLAY_SERVICE_ACCOUNT) return fail('INDISPONIBLE', 503);
  const ticket = await readCookie(request, env);
  if (!ticket) return fail('CONNECTEZ_VOUS', 401);
  const account = await env.DB.prepare(`SELECT email,created_at,first_name,last_name FROM app_identities
    WHERE email=? COLLATE NOCASE AND email_verified_at>0 AND email_verified_device_id=?`).bind(ticket.email,ticket.device).first();
  if (!account) return fail('CONNECTEZ_VOUS', 401);
  const accountId = await accountKey(env.GOOGLE_PLAY_ACCOUNT_SECRET, account);
  if (new URL(request.url).pathname.endsWith('/checkout')) {
    if (await env.DB.prepare(activeLife).bind(account.email).first()) return fail('ACCES_A_VIE', 409);
    return json({ok: true, accountId, product: annualAccessProduct});
  }
  const input = await request.json().catch(() => null);
  const purchaseToken = input?.purchaseToken;
  if (typeof purchaseToken !== 'string' || purchaseToken.length < 1 || purchaseToken.length > 4096) return fail('ACHAT_INVALIDE', 400);
  const google = googlePlayPurchases({packageName: playPackage, getAccessToken: () => playAccessToken(env.GOOGLE_PLAY_SERVICE_ACCOUNT)});
  try {
    const purchase = await google.verify(purchaseToken, accountId, {allowTest: env.GOOGLE_PLAY_ALLOW_TEST === '1'});
    if (purchase.status === 'pending') return fail('ACHAT_EN_ATTENTE', 409);
    if (!['confirmed','consumed'].includes(purchase.status)) return fail('ACHAT_INVALIDE', 400);
    const receipt = hex(await crypto.subtle.digest('SHA-256', encoder.encode(purchaseToken)));
    await env.DB.prepare(schema).run();
    let credited = false;
    let owner;
    if (purchase.status === 'consumed') {
      owner = (await env.DB.prepare('SELECT account_id FROM cs_play_receipts WHERE receipt=?').bind(receipt).first())?.account_id;
    } else {
      const result = await env.DB.batch(creditPlayStatements(env.DB, {receipt, orderId: purchase.orderId,
        account, accountId, device:ticket.device, now:Date.now()}));
      credited = result[1]?.meta?.changes === 1;
      owner = result[2]?.results?.[0]?.account_id;
    }
    if (owner !== accountId) return fail('ACHAT_NON_CREDITE', 409);
    if (purchase.status !== 'consumed') {
      try {
        await google.consume(purchaseToken);
      } catch {
        if ((await google.verify(purchaseToken, accountId, {allowTest: env.GOOGLE_PLAY_ALLOW_TEST === '1'})).status !== 'consumed') {
          return fail('FINALISATION_EN_COURS', 503);
        }
      }
    }
    return json({ok:true, credited, days:accessDays});
  } catch {
    return fail('VERIFICATION_INDISPONIBLE', 503);
  }
}
