import {chromium} from '../../frontend/arsr-contributor/node_modules/playwright/index.mjs'
import {pricingPage,pricingScript} from '../../frontend/arsr-operator/pricing.js'
import assert from 'node:assert/strict'

const browser = await chromium.launch()
try {
  for (const width of [320,1280]) {
    const page = await browser.newPage({viewport:{width,height:820}})
    page.setDefaultTimeout(4000)
    page.on('dialog',dialog=>dialog.accept())
    const id = crypto.randomUUID()
    const initial = {id:crypto.randomUUID(),commissionRateBps:1000,effectiveFrom:new Date().toISOString()}
    const data = {items:[],commissions:[initial]}
    const writes = []
    await page.route('**/*',route=>{
      const request = route.request()
      const path = new URL(request.url()).pathname
      if (path === '/pricing') return route.fulfill({body:pricingPage('fixture'),contentType:'text/html'})
      if (path === '/pricing.js') return route.fulfill({body:pricingScript,contentType:'text/javascript'})
      if (request.method() === 'GET') return route.fulfill({json:{success:true,data}})
      assert.equal(request.headers()['x-csrf-token'],'fixture')
      const body = request.postDataJSON()
      writes.push(body)
      if (path.endsWith('/commissions')) {
        initial.effectiveUntil = new Date().toISOString()
        data.commissions.unshift({...body,effectiveFrom:initial.effectiveUntil})
      } else data.items = [{...body,id,version:1}]
      return route.fulfill({json:{success:true,data:{id}}})
    })
    await page.goto('https://goat.arsr.shop/pricing')
    await page.click('#add')
    await page.fill('#name','Tea')
    await page.fill('#icon','🍵')
    await page.fill('#price','100')
    await page.check('#active')
    await page.fill('#reason','Review')
    await page.getByText('Save item').click()
    await page.getByText('Tea',{exact:false}).click()
    await page.uncheck('#active')
    await page.fill('#reason','Review')
    await page.getByText('Save item').click()
    await page.getByText('Inactive',{exact:false}).waitFor()
    await page.fill('#rate','4.25')
    await page.fill('#why','Review')
    await page.getByText('Change commission').click()
    await page.getByText('Current rate 4.25%').waitFor()
    assert.equal(writes.length,3)
    assert.equal(writes[0].priceInPaise,10000)
    assert.equal(writes[1].version,1)
    assert.equal(writes[1].active,false)
    assert.equal(writes[2].expectedId,initial.id)
    assert.equal(writes[2].commissionRateBps,425)
    assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth),width)
    console.log('Pricing UI passed at',width)
    await page.close()
  }
} finally { await browser.close() }
