import {chromium} from '../../frontend/arsr-contributor/node_modules/playwright/index.mjs'
import assert from 'node:assert/strict'
import {directory,clientScript} from '../../frontend/arsr-operator/directory.js'
const browser = await chromium.launch()
try {
for(const width of [320,1280]){
 const page = await browser.newPage({viewport:{width,height:860}})
 page.setDefaultTimeout(4000)
 const errors=[]
 page.on('pageerror',error=>errors.push(error.message))
 page.on('dialog',dialog=>dialog.accept())
 const item={contributorId:crypto.randomUUID(),username:'sampleuser',fullName:'Sample User',status:'INACTIVE',version:0,categoryId:crypto.randomUUID()}
 let created = false
 await page.route('**/*',async route=>{
  const request=route.request()
  const path=new URL(request.url()).pathname
  if(path==='/contributors') return route.fulfill({contentType:'text/html',body:directory('csrf')})
  if(path==='/directory.js') return route.fulfill({contentType:'text/javascript',body:clientScript})
  let data=item
  if (request.method()!=='GET')assert.equal(request.headers()['x-csrf-token'],'csrf')
  if(path.endsWith('/categories'))data={categories:[{categoryId:item.categoryId,name:'Education'}]}
  if(path.endsWith('/contributors')){
   if(request.method()==='POST'){
    assert.equal(request.postDataJSON().username,item.username)
    created=true
    data={contributorId:item.contributorId,initialPassword:'fixture'}
   }else data={contributors:created?[item]:[],hasMore:false}
  }
  if(path.endsWith('/status'))item.status=request.postDataJSON().status
  if(path.endsWith('/password-reset'))data={contributorId:item.contributorId,initialPassword:'replacement'}
  await route.fulfill({json:{success:true,data}})
 })
 await page.goto('https://goat.arsr.shop/contributors')
 await page.click('#new')
 for(const [name,value] of Object.entries({fullName:item.fullName,email:'example@example.org',primaryPhone:'+919000000011',reason:'Approved'}))
   await page.fill('#create [name='+name+']',value)
 await page.selectOption('#create select',item.categoryId)
 await page.setInputFiles('input[type=file]',{name:'sample.png',mimeType:'image/png',buffer:Buffer.from('sample')})
 await page.click('#create button')
 await page.waitForSelector('dialog[open]')
 await page.click('dialog button')
 await page.waitForFunction(()=>document.getElementById('password').textContent==='')
 for(const action of ['ACTIVE','BLOCKED','INACTIVE','reset']){
   await page.selectOption('#action',action)
   await page.fill('#manage [name=reason]','Approved')
   await page.click('#manage button')
   if(action==='reset')await page.waitForSelector('dialog[open]')
   else await page.waitForFunction(state=>document.getElementById('hint').textContent.includes(state),action)
 }
 assert.deepEqual(errors,[])
 assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),true)
 console.log('PASS operator UI',width)
 await page.close()
}
} finally {await browser.close()}
