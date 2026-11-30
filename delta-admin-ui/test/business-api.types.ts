// Compile only. Check contracts at the public and domain entry points; never send a request.
import { adminPlayerUpdate, csRefundCreate, adminRefundApprove } from '../src/api/business.js'
import { csRefundSubmitReview } from '../src/api/finance.js'
import { saveProductSku } from '../src/api/product.js'
function examples() {
  adminPlayerUpdate(7, { nickname: 'fixture', albumImages: [] })
  csRefundCreate(21, { amount: 1, reason: 'fixture' })
  csRefundSubmitReview(12, { recommendation: 'fixture', note: 'fixture' })
  adminRefundApprove(12)
  saveProductSku(7, { name: 'fixture', price: 1, stock: 3, enabled: true })
  // @ts-expect-error inventory cannot be omitted
  saveProductSku(7, { name: 'fixture', price: 1, enabled: true })
  // @ts-expect-error the player gallery cannot be a single string
  adminPlayerUpdate(7, { albumImages: 'not an array' })
  // @ts-expect-error refunds use a numeric amount
  csRefundCreate(21, { amount: '1' })
  // @ts-expect-error the approval note is not an amount
  adminRefundApprove(12, { amount: 9 })
}
void examples
