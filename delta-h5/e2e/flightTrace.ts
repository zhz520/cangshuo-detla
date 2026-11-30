import {expect,type Page} from '@playwright/test'
import {mkdir,writeFile} from 'node:fs/promises'
import {join} from 'node:path'

// Sample the painted bitmap, not only the clipping wrapper or intended last keyframe.
export async function traceFlight(page:Page,key:string,action:()=>Promise<unknown>,label:string){
  const dir=process.env.DELTA_VISUAL_DIR && join(process.env.DELTA_VISUAL_DIR,'flights',label)
  if(dir)await mkdir(dir,{recursive:true})
  const client=dir?await page.context().newCDPSession(page):undefined,pictures:Buffer[]=[]
  if(client){client.on('Page.screencastFrame', f=>{
    void client.send('Page.screencastFrameAck',{sessionId:f.sessionId}).catch(()=>{})
    if(pictures.length<75)pictures.push(Buffer.from(f.data,'base64'))
  });await client.send('Page.startScreencast',{format:'jpeg',quality:65,maxWidth:400,maxHeight:760,everyNthFrame:1})}
  try{
    const samples=page.evaluate(key=>new Promise<{t:number,w:number,h:number,x:number,y:number,count:number}[]>(resolve=>{
      const out:{t:number,w:number,h:number,x:number,y:number,count:number}[]=[]
      const until=performance.now()+4500
      function frame(t:number){
        const layer=document.querySelector('[data-shared-flight="'+key+'"]'),imgs=layer?.querySelectorAll('img'),b=imgs?.[0]?.getBoundingClientRect()
        if(b)out.push({t,w:b.width,h:b.height,x:b.x,y:b.y,count:imgs!.length})
        if((!b&&out.length)||t>until)resolve(out);else requestAnimationFrame(frame)
      }
      requestAnimationFrame(frame)
    }),key)
    await action()
    const rows=await samples
    if(dir)await writeFile(join(dir,'frames.json'),JSON.stringify(rows))
    expect(rows.length).toBeGreaterThanOrEqual(3)
    expect(rows.every(f=>f.count===1)).toBe(true)
    for(const axis of ['w','h'] as const){
      const sign=Math.sign(rows.at(-1)![axis]-rows[0]![axis])
      for(let i=1;i<rows.length;i++)expect(sign*(rows[i]![axis]-rows[i-1]![axis])).toBeGreaterThanOrEqual(-.6)
    }
  }finally{
    if(client){await client.send('Page.stopScreencast');await client.detach()
      await Promise.all(pictures.map((pic,i)=>writeFile(join(dir!,String(i).padStart(3,'0')+'.jpg'),pic)))}
  }
}