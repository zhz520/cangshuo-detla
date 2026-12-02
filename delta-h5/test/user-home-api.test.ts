import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { getHomeReviews, getHomeFollows, getPublicUserHome, updateProfile } from '../src/features/account/api'

describe('public user home HTTP contract',()=>{
  const fetcher=vi.fn()
  const uid='9007199254740993', signal=new AbortController().signal
  beforeEach(()=>{
    vi.stubGlobal('window',{location:{origin:'https://fixture.invalid'}})
    vi.stubGlobal('fetch',fetcher)
    fetcher.mockReset()
  })
  afterEach(()=>vi.unstubAllGlobals())
  it.each([['reviews',getHomeReviews],['follows',getHomeFollows]] as const)('adapts %s PageResult without sending a user credential',async(list,read)=>{
    fetcher.mockResolvedValue(Response.json({code:200,data:{total:11,rows:[{id:'11',playerId:'74'}]}}))
    expect(await read(uid,2,signal)).toEqual({pages:2,records:[{id:'11',playerId:'74'}]})
    const [url,options]=fetcher.mock.calls[0]
    expect(url.pathname).toBe('/api/app/users/'+uid+'/'+list)
    expect(Object.fromEntries(url.searchParams)).toEqual({pageNum:'2',pageSize:'10'})
    expect(options.headers.Authorization).toBeUndefined()
    expect(options.cache).toBe('no-store')
  })
  it('rejects invalid user IDs before reading a public list',async()=>{
    expect(()=>getPublicUserHome('0')).toThrow('无效编号')
    await expect(getHomeFollows('invalid',1,signal)).rejects.toThrow('无效编号')
    expect(fetcher).not.toHaveBeenCalled()
  })
  it('sends only the edited profile fields on the authenticated route',async()=>{
    fetcher.mockResolvedValue(Response.json({code:200}))
    await updateProfile('fixture-only',{bio:'',publicShowReviews:false})
    const [url,options]=fetcher.mock.calls[0]
    expect(url.pathname).toBe('/api/user/profile')
    expect(options).toMatchObject({method:'PUT',headers:{Authorization:'Bearer fixture-only'}})
    expect(JSON.parse(options.body)).toEqual({bio:'',publicShowReviews:false})
  })
})
