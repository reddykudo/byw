import { createRemoteJWKSet, jwtVerify } from 'jose'

const keys = new Map()
function accessKeys(issuer) {
  if (!keys.has(issuer)) {
    keys.set(issuer, createRemoteJWKSet(new URL('/cdn-cgi/access/certs', issuer)))
  }
  return keys.get(issuer)
}

function respond(status, body) {
  return new Response(body, {status, headers: {
    'Content-Type': 'text/html; charset=utf-8',
    'Cache-Control': 'private, no-store',
    'Content-Security-Policy': "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'",
    'X-Content-Type-Options': 'nosniff',
    'Referrer-Policy': 'no-referrer'
  }})
}

export async function handle(request, env, resolveKeys = accessKeys) {
  const url = new URL(request.url)
  if (url.origin !== 'https://admin.arsr.shop' || url.pathname !== '/') return respond(404, 'Not found')
  if (request.method !== 'GET') return respond(405, 'Method unavailable')
  const token = request.headers.get('Cf-Access-Jwt-Assertion')
  const {ACCESS_TEAM, ACCESS_AUD, ADMIN_EMAIL} = env
  if (!token || !ACCESS_AUD || !ADMIN_EMAIL || !/^[a-z0-9-]{1,63}$/.test(ACCESS_TEAM || '')) {
    return respond(403, 'Access denied')
  }
  const issuer = 'https://' + ACCESS_TEAM + '.cloudflareaccess.com'
  try {
    const {payload} = await jwtVerify(token, resolveKeys(issuer), {
      issuer, audience: ACCESS_AUD, algorithms: ['RS256'], requiredClaims: ['exp', 'email']
    })
    if (payload.email !== ADMIN_EMAIL) return respond(403, 'Access denied')
  } catch {
    return respond(403, 'Access denied')
  }
  return respond(200, `<!doctype html><html lang="en"><meta charset="utf-8">
    <meta name="viewport" content="width=device-width,initial-scale=1">
    <title>BYW infrastructure</title>
    <style>body{background:#101d28;color:#eef6fa;font:17px system-ui;margin:10vh auto;padding:1rem;max-width:34rem}
    small{letter-spacing:.14em;color:#66dec1}p,span{color:#b6c6d4}
    div{display:flex;justify-content:space-between;padding:1rem 0;border-bottom:1px solid #344653}</style>
    <small>BYW / SANDBOX</small><h1>Infrastructure</h1>
    <p>AWS is disconnected. Server status and controls are unavailable.</p>
    ${['NGINX','Contributor','Order','Payment','PostgreSQL'].map(name =>
      '<div>' + name + '<span>Unknown</span></div>').join('')}</html>`)
}

export default {fetch: (request, env) => handle(request, env)}
