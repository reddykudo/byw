import {chromium} from '../../frontend/arsr-contributor/node_modules/playwright/index.mjs'
import assert from 'node:assert/strict'
import {bankPage,bankScript} from '../../frontend/arsr-operator/bank.js'

const browser = await chromium.launch()
try {
  for (const width of [320,1280]) {
    const page = await browser.newPage({viewport:{width,height:850}})
    page.setDefaultTimeout(4000)
    const account = {paymentAccountId:crypto.randomUUID(),accountNumberLastFour:'6789',
      ifscCode:'SBIN0001234',verificationStatus:'PENDING',status:'INACTIVE'}
    const row = {contributorId:crypto.randomUUID(),username:'sampleuser',contributorStatus:'ACTIVE',
      revision:'fixture',paymentEligible:true,activeLastFour:'0123',account}
    let writes = 0
    await page.route('**/*',route => {
      const request = route.request()
      const url = new URL(request.url())
      if (url.pathname === '/bank-accounts') return route.fulfill({contentType:'text/html',body:bankPage('token')})
      if (url.pathname === '/bank.js') return route.fulfill({contentType:'text/javascript',body:bankScript})
      if (request.method() === 'PATCH') {
        writes++
        assert.equal(request.headers()['x-csrf-token'],'token')
        assert.deepEqual(request.postDataJSON(),{status:'ACTIVE',verificationStatus:'VERIFIED',reason:'Checked',revision:'fixture'})
        return route.fulfill({json:{success:true,data:{}}})
      }
      return route.fulfill({json:{success:true,data:{accounts:writes ? [] : [row],hasNext:false}}})
    })
    await page.goto('https://goat.arsr.shop/bank-accounts')
    await page.getByText('Verify and activate').click()
    assert.match(await page.locator('#warning').textContent(),/0123/)
    assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth),width)
    await page.getByText('Confirm',{exact:true}).click()
    assert.equal(writes,0)
    await page.fill('#reason','Checked')
    await page.getByText('Confirm',{exact:true}).click()
    await page.getByText(/Decision saved/).waitFor()
    assert.equal(writes,1)
    await page.close()
    console.log('Bank review passed at',width)
  }
} finally { await browser.close() }
