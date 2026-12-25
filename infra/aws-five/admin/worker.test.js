import test from 'node:test'
import assert from 'node:assert/strict'
import {generateKeyPair, SignJWT} from 'jose'
import {handle} from './worker.js'

const env = {ACCESS_TEAM:'example', ACCESS_AUD:'admin', ADMIN_EMAIL:'owner@example.org'}
const {publicKey, privateKey} = await generateKeyPair('RS256')
async function page(overrides = {}, config = env, method = 'GET') {
  const token = await new SignJWT({email:env.ADMIN_EMAIL, iss:'https://example.cloudflareaccess.com',
    aud:'admin', exp:Math.floor(Date.now()/1000)+60, ...overrides})
    .setProtectedHeader({alg:'RS256'}).sign(privateKey)
  return handle(new Request('https://admin.arsr.shop/', {method, headers:{'Cf-Access-Jwt-Assertion':token}}),
    config, () => publicKey)
}
test('owner sees only disconnected status', async () => {
  const response = await page()
  assert.equal(response.status, 200)
  assert.match(response.headers.get('Cache-Control'), /no-store/)
  assert.match(await response.text(), /AWS is disconnected/)
})
test('deny invalid claims', async () => {
  for (const claims of [{exp:1},{email:'other@example.org'},{aud:'other'},{iss:'other'}])
    assert.equal((await page(claims)).status,403)
})
test('deny missing configuration, missing assertion and writes', async () => {
  assert.equal((await page({},{})).status,403)
  assert.equal((await handle(new Request('https://admin.arsr.shop/'),env)).status,403)
  assert.equal((await page({},env,'POST')).status,405)
})
