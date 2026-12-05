const day = 86400000;
export const rewardDays = subscribed => subscribed ? 5 : 1;
const ticketLifetime = 6 * 60 * 60 * 1000;
const keyUrl = 'https://www.gstatic.com/admob/reward/verifier-keys.json';
const currentReward = 'acces_couteau_suisse';
const schema = `CREATE TABLE IF NOT EXISTS cs_ad_rewards (
  nonce TEXT PRIMARY KEY, owner TEXT NOT NULL, issued_at INTEGER NOT NULL,
  days INTEGER NOT NULL CHECK(days IN (1,5)), target_id INTEGER, granted_at INTEGER, transaction_id TEXT UNIQUE
)`;
const index = 'CREATE INDEX IF NOT EXISTS cs_ad_rewards_owner ON cs_ad_rewards(owner,granted_at,issued_at)';
const json = (body,status=200) => Response.json(body,{status,headers:{'cache-control':'private, no-store'}});
const disabled = () => json({ok:false,error:'INDISPONIBLE'},503);
const encode = value => new TextEncoder().encode(value);
const decode = value => Uint8Array.from(atob(value.replaceAll('-','+').replaceAll('_','/')), c => c.charCodeAt(0));
let keys;
let keysUntil=0;

export function p256Signature(bytes) {
  if(bytes.length<8 || bytes[0]!==48 || bytes[1]!==bytes.length-2)return null;
  let p=2;
  const output=new Uint8Array(64);
  for(let i=0;i<2;i++){
    if(bytes[p++]!==2)return null;
    const length=bytes[p++];
    if(!length || length>33 || p+length>bytes.length || (bytes[p]&128))return null;
    const padded=bytes[p]===0;
    if((padded&&length>1&&!(bytes[p+1]&128)) || (length===33&&!padded))return null;
    const start=p+(length===33?1:0), end=p+length;
    output.set(bytes.subarray(start,end),i*32+32-(end-start));
    p=end;
  }
  return p===bytes.length?output:null;
}

async function verifierKey(id){
  if(!keys||keysUntil<Date.now()||!keys.some(key=>String(key.keyId)===id)){
    const reply=await fetch(keyUrl,{redirect:'error',signal:AbortSignal.timeout(6000),
      cf:{cacheTtl:900,cacheEverything:true}});
    if(!reply.ok)throw Error('AdMob verification keys unavailable');
    keys=(await reply.json()).keys;
    if(!Array.isArray(keys))throw Error('AdMob verification keys invalid');
    keysUntil=Date.now()+900000;
  }
  return keys.find(key=>String(key.keyId)===id);
}

export async function verifyRewardQuery(query, getKey=verifierKey){
  const match=/^(.+)&signature=([A-Za-z0-9_=-]+)&key_id=(\d{1,20})$/.exec(query);
  if(!match||query.length>4096)return null;
  const payload=new URLSearchParams(match[1]);
  for(const name of ['ad_unit','custom_data','reward_amount','reward_item','transaction_id','timestamp']){
    if(payload.getAll(name).length!==1)return null;
  }
  const signature=p256Signature(decode(match[2]));
  if(!signature)return null;
  const matched=await getKey(match[3]);
  if(!matched?.base64)return null;
  const key=await crypto.subtle.importKey('spki',decode(matched.base64),{name:'ECDSA',namedCurve:'P-256'},false,['verify']);
  return await crypto.subtle.verify({name:'ECDSA',hash:'SHA-256'},key,signature,encode(match[1]))
    ? payload : null;
}

const eligibleAccount = `s.active=1 AND (s.lifetime=1 OR julianday(s.expires_at)>julianday('now'))
  AND s.code_hash NOT LIKE 'ad-reward:%' AND s.code_hash NOT LIKE 'invite-week-%' AND s.code_hash NOT LIKE 'market-bonus-%'`;

export function grantAdStatements(db,{nonce,transaction,now}){
  const guard=`r.nonce=? AND r.granted_at IS NULL AND r.issued_at>=? AND i.email_verified_at>0 AND i.email_verified_device_id<>''
    AND NOT EXISTS(SELECT 1 FROM cs_ad_rewards repeat WHERE repeat.transaction_id=? OR
      (repeat.owner=r.owner AND repeat.granted_at+repeat.days*86400000>?))
    AND NOT EXISTS(SELECT 1 FROM subscriptions s WHERE s.recovery_email_mask=i.email COLLATE NOCASE
      AND s.active=1 AND s.lifetime=1)
    AND NOT EXISTS(SELECT 1 FROM market_user_sanctions b WHERE b.app_banned=1 AND
      (lower(b.email)=lower(i.email) OR b.last_device_id=i.email_verified_device_id))`;
  const binding=[nonce,now-ticketLifetime,transaction,now];
  const mark=()=>db.prepare('UPDATE cs_ad_rewards SET granted_at=?,transaction_id=? WHERE nonce=? AND granted_at IS NULL AND changes()=1')
    .bind(now,transaction,nonce);
  return [
    db.prepare(`UPDATE subscriptions AS target SET expires_at=strftime('%Y-%m-%dT%H:%M:%fZ',
      MAX(julianday('now'),COALESCE((SELECT MAX(julianday(s.expires_at)) FROM subscriptions s
        WHERE s.active=1 AND s.recovery_email_mask=target.recovery_email_mask COLLATE NOCASE),0)),'+5 days'),
      updated_at=CURRENT_TIMESTAMP
      WHERE target.active=1 AND target.lifetime=0 AND target.id=(
        SELECT r.target_id FROM cs_ad_rewards r JOIN app_identities i ON r.owner=lower(i.email)||'|'||i.created_at
        WHERE ${guard} AND r.days=5 AND target.recovery_email_mask=i.email COLLATE NOCASE)`).bind(...binding),
    mark(),
    db.prepare(`INSERT OR IGNORE INTO subscriptions(code_hash,expires_at,active,lifetime,phone_device,
      recovery_email_mask,account_first_name,account_last_name,account_updated_at,duration_days,redeemed_at)
      SELECT ?,strftime('%Y-%m-%dT%H:%M:%fZ',MAX(julianday('now'),COALESCE(
        (SELECT MAX(julianday(s.expires_at)) FROM subscriptions s WHERE s.active=1 AND s.recovery_email_mask=i.email COLLATE NOCASE),0)), '+1 day'),
        1,0,i.email_verified_device_id,i.email,i.first_name,i.last_name,?,1,?
      FROM cs_ad_rewards r JOIN app_identities i ON r.owner=lower(i.email)||'|'||i.created_at
      WHERE ${guard} AND r.days=1`).bind('ad-reward:'+nonce,now,now,...binding),
    mark(),
  ];
}

export async function adRewardRoute(req,env,readCookie,isTrial){
  const unit=env.ADMOB_REWARD_UNIT?.split('/').at(-1);
  if(env.ADMOB_REWARD_ENABLED!=='1'||!/^\d{1,20}$/.test(unit||''))return disabled();
  const url=new URL(req.url);
  const action=url.pathname.split('/').pop();
  const now=Date.now();
  if(action==='ssv'){
    if(req.method!=='GET')return json({ok:false},405);
    let params;
    try{params=await verifyRewardQuery(url.search.slice(1));}catch{return json({ok:false},503);}
    if(!params || params.get('ad_unit')!==unit || params.get('reward_item')!==currentReward ||
      params.get('reward_amount')!=='1' || !/^[a-f0-9-]{36}$/.test(params.get('custom_data')) ||
      !/^[a-f0-9]{12,128}$/i.test(params.get('transaction_id')))return json({ok:false},403);
    const timestamp=Number(params.get('timestamp'));
    if(!Number.isSafeInteger(timestamp)||timestamp>now+5*60000||timestamp<now-ticketLifetime)return json({ok:false},403);
    await env.DB.batch(grantAdStatements(env.DB,{nonce:params.get('custom_data'),
      transaction:params.get('transaction_id'),now}));
    return json({ok:true});
  }
  if(req.method!==(action==='start'?'POST':'GET')||action==='start'&&req.headers.get('origin')!==url.origin)
    return json({ok:false},403);
  const ticket=await readCookie(req,env);
  if(!ticket)return json({ok:false,error:'CONNECTEZ_VOUS'},401);
  const account=await env.DB.prepare(`SELECT email,created_at FROM app_identities i WHERE i.email=? COLLATE NOCASE
    AND i.email_verified_device_id=? AND i.email_verified_at>0 AND NOT EXISTS(
      SELECT 1 FROM market_user_sanctions b WHERE b.app_banned=1 AND
        (lower(b.email)=lower(i.email) OR b.last_device_id=i.email_verified_device_id))`).bind(ticket.email,ticket.device).first();
  if(!account)return json({ok:false,error:'CONNECTEZ_VOUS'},401);
  await env.DB.batch([env.DB.prepare(schema),env.DB.prepare(index)]);
  const owner=account.email.toLowerCase()+'|'+account.created_at;
  const last=await env.DB.prepare('SELECT MAX(granted_at+days*86400000) AS next_at FROM cs_ad_rewards WHERE owner=?').bind(owner).first();
  const retryMs=Math.max(0,Number(last?.next_at||0)-now);
  if(retryMs)return json({ok:true,retryMs,allowed:false});
  const candidates=(await env.DB.prepare(`SELECT s.* FROM subscriptions s WHERE s.recovery_email_mask=? COLLATE NOCASE
    AND (${eligibleAccount}) AND (s.lifetime=1 OR s.phone_device=?) ORDER BY s.lifetime DESC,s.expires_at DESC`)
    .bind(account.email,ticket.device).all()).results||[];
  if(account.email.toLowerCase()==='appli.suzon@gmail.com')return json({ok:true,allowed:false,retryMs:0});
  let paid=null;
  for(const candidate of candidates){
    if(candidate.lifetime)return json({ok:true,allowed:false,retryMs:0});
    if(!paid&&!await isTrial(candidate,env))paid=candidate;
  }
  const days=rewardDays(!!paid);
  if(action!=='start')return json({ok:true,allowed:true,days,retryMs:0});
  const nonce=crypto.randomUUID();
  await env.DB.batch([env.DB.prepare('DELETE FROM cs_ad_rewards WHERE granted_at IS NULL AND issued_at<?').bind(now-ticketLifetime),
    env.DB.prepare('INSERT INTO cs_ad_rewards(nonce,owner,issued_at,days,target_id) VALUES(?,?,?,?,?)').bind(nonce,owner,now,days,paid?.id??null)]);
  return json({ok:true,allowed:true,nonce,days,retryMs:0});
}
