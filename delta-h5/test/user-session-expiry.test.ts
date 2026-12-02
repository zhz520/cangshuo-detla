import {afterEach,beforeEach,describe,expect,it,vi} from 'vitest'
import {createPinia,setActivePinia} from 'pinia'
import {bindSessionGuard,request,type Role} from '../src/integrations/http'
import {useSession} from '../src/integrations/session'

const key=(r:Role)=>'delta-h5:session:fixture.invalid:'+r
const response=(status:number,code:number)=>Response.json({code},{status})
const pending=(role?:Role,token?:string,signal?:AbortSignal)=>request('/fixture',{role,token,signal}).catch(e=>e.code)
describe('user credential owning a rejected request',()=>{
  let session:ReturnType<typeof useSession>,persisted:Map<string,string>
  let reply:(r:Response)=>void
  beforeEach(()=>{
    vi.stubGlobal('window',{location:{origin:'https://fixture.invalid'}})
    vi.stubGlobal('location',{host:'fixture.invalid'})
    persisted=new Map()
    vi.stubGlobal('localStorage',{getItem:(k:string)=>persisted.get(k)??null,setItem:(k:string,v:string)=>persisted.set(k,v),removeItem:(k:string)=>persisted.delete(k)})
    setActivePinia(createPinia());session=useSession();bindSessionGuard(session.guardRequest)
    for(const role of ['user','player','cs'] as const)session.setToken(role,'fixture-'+role)
    vi.stubGlobal('fetch',()=>new Promise<Response>(resolve=>{reply=resolve}))
  })
  afterEach(()=>vi.unstubAllGlobals())
  it.each([response(401,401),response(200,401),new Response(null,{status:401})])('expires only the rejected user',async res=>{
    const job=pending('user','fixture-user');reply(res);expect(await job).toBe(401)
    expect(session.tokens).toMatchObject({user:'',player:'fixture-player',cs:'fixture-cs'})
    expect(persisted.has(key('user'))).toBe(false)
  })
  it.each(['fixture-new','fixture-user'])('preserves a new login even when its token string is reused (%s)',async next=>{
    const old=pending('user','fixture-user')
    session.setToken('user',next);reply(response(401,401));await old
    expect(session.tokens.user).toBe(next);expect(persisted.get(key('user'))).toBe(next)
  })
  it('expires only the current player and ignores superseded responses',async()=>{
    const a=pending('player','fixture-player');session.setToken('player','fixture-player');reply(response(401,401));await a
    expect(session.tokens.player).toBe('fixture-player')
    const b=pending('player','fixture-player');reply(response(200,401));await b
    expect(session.tokens.player).toBe('');expect(session.tokens.user).toBe('fixture-user')
  })
  it.each(['cs','player','guest',undefined] as const)('ignores a 401 for role %s',async role=>{
    const job=pending(role,role?'fixture-user':undefined);reply(response(401,401));await job
    expect(session.tokens.user).toBe('fixture-user')
    expect(session.tokens.player).toBe('fixture-player');expect(session.tokens.cs).toBe('fixture-cs')
  })
  it.each([[403,403],[500,401],[200,403]])('ignores non-auth failure %i/%i',async(status,code)=>{
    const job=pending('user','fixture-user');reply(response(status,code));await job
    expect(session.tokens.user).toBe('fixture-user')
  })
  it('ignores a cancelled request and a request never owned by this user',async()=>{
    const ac=new AbortController(),a=pending('user','fixture-user',ac.signal)
    ac.abort();reply(response(401,401));await a
    const b=pending('user','other');reply(response(401,401));await b
    expect(session.tokens.user).toBe('fixture-user')
  })
})
