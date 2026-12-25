import {chromium} from '../../frontend/arsr-contributor/node_modules/playwright/index.mjs'
import {transactionsPage,transactionsScript} from '../../frontend/arsr-operator/transactions.js'
import assert from 'node:assert/strict'

const browser = await chromium.launch()
try {
  for (const width of [320,1280]) {
    const page = await browser.newPage({viewport:{width,height:840}})
    page.setDefaultTimeout(4000)
    const order = {orderId:crypto.randomUUID(),contributorId:crypto.randomUUID(),itemName:'Tea',status:'SUCCESSFUL',
      totalInPaise:5120,priceInPaise:5000,feeInPaise:102,taxInPaise:18,commissionRateBps:1000,
      commissionInPaise:500,entitlementInPaise:4500,createdAt:new Date().toISOString(),completedAt:new Date().toISOString(),appliedRevision:3}
    const payment = {orderId:order.orderId,providerOrderId:'order_example',status:'PAID',revision:3,amountInPaise:5120,
      ledgerCaptures:1,acceptedCaptures:1,events:[{source:'Delivery',type:'PAYMENT_SUCCESSFUL',state:'DELIVERED',recordedAt:order.createdAt}]}
    let status = 200
    let reads = 0
    const errors = []
    page.on('pageerror',error=>errors.push(error.message))
    await page.route('**/*',route=>{
      const request = route.request()
      const url = new URL(request.url())
      assert.equal(request.method(),'GET')
      if (url.pathname === '/transactions') return route.fulfill({contentType:'text/html',body:transactionsPage()})
      if (url.pathname === '/transactions.js') return route.fulfill({contentType:'text/javascript',body:transactionsScript})
      if (url.pathname.endsWith('/transactions')) {
        reads++
        const id = url.searchParams.get('orderId')
        return route.fulfill({json:{success:true,data:{orders:!id || id===order.orderId ? [order]:[],page:1,hasNext:false}}})
      }
      assert.ok(url.pathname.endsWith('/payment-investigations/'+order.orderId))
      return route.fulfill({status,json:status===200 ? {success:true,data:payment} :
        {success:false,code:status===404?'NOT_FOUND':'SERVICE_UNAVAILABLE',requestId:crypto.randomUUID()}})
    })
    await page.goto('https://goat.arsr.shop/transactions')
    await page.getByText('Tea · ₹51.20').click()
    await page.getByText('DELIVERED',{exact:true}).waitFor()
    assert.equal(await page.locator('.warning').count(),0)
    assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth),width)
    payment.timingHold=true
    payment.unexpectedCaptures=1
    payment.amountInPaise=7000
    await page.getByText('Refresh order and payment').click()
    await page.getByText(/amounts differ/).waitFor()
    assert.equal(await page.locator('.warning').count(),3)
    for (const code of [404,503]) {
      status=code
      await page.getByText('Refresh order and payment').click()
      await page.getByText(code===404?/No matching payment/:/Payment records unavailable/).waitFor()
      assert.equal(await page.getByText('DELIVERED',{exact:true}).count(),0)
    }
    const before = reads
    await page.fill('[name=orderId]','invalid')
    await page.getByText('Search',{exact:true}).click()
    await page.getByText(/valid UUIDv4/).waitFor()
    assert.equal(reads,before)
    await page.fill('[name=orderId]',crypto.randomUUID())
    await page.getByText('Search',{exact:true}).click()
    await page.getByText('No matching orders.').waitFor()
    assert.deepEqual(errors,[])
    await page.close()
    console.log('Transactions passed at',width)
  }
} finally { await browser.close() }
