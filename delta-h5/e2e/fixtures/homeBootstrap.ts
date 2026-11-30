// Data builder only: each scenario must explicitly handle GET /api/public/bootstrap.
// No network interception, envelope fallback, or reads from the legacy endpoint mocks.
type Id = number | string
type Text = string | null
type Amount = number | string | null
type Banner = {id:Id; imageUrl?:Text; title?:Text; subtitle?:Text; buttonText?:Text; linkType?:Text; linkValue?:Text}
type Root = {id:Id; name:string; icon?:Text; iconSize?:number|null; hasChildren:boolean}
type Card = {id:Id; name:string; subtitle?:Text; coverImage?:Text; price?:Amount; skuRequired?:boolean; skuStartingPrice?:Amount}
export type HomeFixture = {site?:Record<string,string>; banners?:readonly Banner[]; categories?:readonly Root[]; products?:readonly Card[]}

export function homeBootstrap({site={},banners=[],categories=[],products=[]}:HomeFixture={}) {
  if(products.length>20)throw new Error('A bootstrap fixture can contain at most 20 recommendation cards')
  return {
    site,
    banners:banners.map(({id,imageUrl=null,title=null,subtitle=null,buttonText=null,linkType=null,linkValue=null})=>
      ({id,imageUrl,title,subtitle,buttonText,linkType,linkValue})),
    categories:categories.map(({id,name,icon=null,iconSize=null,hasChildren})=>({id,name,icon,iconSize,hasChildren})),
    products:products.map(({id,name,subtitle=null,coverImage=null,price=null,skuRequired=false,skuStartingPrice=null})=>
      ({id,name,subtitle,coverImage,price,skuRequired,skuStartingPrice})),
  }
}
