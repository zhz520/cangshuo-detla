// Shared source for the editor and the reviewed canonical MySQL seed.
// Template markup is limited to h2 and p without attributes, supported by both readers.
export const legalTemplates = [
  {
    key: 'user_agreement',
    label: '用户协议',
    html: [
      '<h2>服务与运营者</h2>',
      '<p>本页为通用说明，尚未列出本站完整的经营信息和服务条款。站点的实际运营者、联系方式，以及由其他经营者提供服务时的相关信息，请查阅本站公开的经营资料。</p>',
      '<h2>下单与履约</h2>',
      '<p>本站提供电竞服务浏览和下单入口。下单前请核对商品说明、所选规格、服务内容和结算页显示的应付金额。支付方式以结算时可用的渠道为准；订单详情可用于查看订单状态和服务进度。</p>',
      '<h2>售后与争议</h2>',
      '<p>需要取消、退款或反馈服务问题时，可查看订单详情中的相应入口，或通过本站公布的客服渠道联系运营者。请保留订单和沟通记录。可先与经营者协商，也可依法投诉、申请调解或通过其他法定途径解决争议。本说明不限制消费者依法享有的权利。</p>'
    ].join('')
  },
  {
    key: 'privacy_policy',
    label: '隐私政策',
    html: [
      '<h2>个人信息处理者</h2>',
      '<p>本页为通用说明，尚未列出本站完整的个人信息处理规则。实际处理者名称、联系和权利申请方式，请查阅本站运营者核实后公布的说明。</p>',
      '<h2>处理目的、方式与范围</h2>',
      '<p>选择手机号登录时，站点接收您填写的手机号，并按所选方式验证身份。若启用且您选择微信登录，站点使用微信授权结果识别或绑定账号。下单时，站点接收所选商品及您提交的必要订单资料，用于生成订单、提供服务及处理售后。游客下单时，填写的手机号和查单凭证信息用于验证查单身份。发起投诉或联系客服时，您主动提交的说明和材料用于处理相应请求。</p>',
      '<h2>保存期限与第三方</h2>',
      '<p>各类信息的实际保存期限、确定标准和到期处理方式，由运营者在本站正式隐私政策中说明。若启用短信、微信授权或第三方支付等服务，具体服务提供者、涉及的信息、处理目的和方式，以本站核实后公布的资料及对应服务页面为准。通用模板不代表本站启用了全部服务。</p>',
      '<h2>您的权利</h2>',
      '<p>您可使用本站提供的账户管理功能管理账号，也可通过运营者公开的权利申请渠道，依法请求查阅、复制、更正、删除个人信息、撤回同意或咨询与投诉。使用账户注销入口前，请阅读页面提示。</p>'
    ].join('')
  },
  {
    key: 'about_us',
    label: '关于我们',
    html: [
      '<h2>站点与服务</h2>',
      '<p>本站提供电竞服务浏览、订单查询与客服入口。本页为通用说明，不代表实际运营主体的身份、资质或服务承诺。运营者名称、经营地址、联系方式及依法应公开的其他信息，请查阅本站运营者公布的实际资料。</p>',
      '<h2>联系与售后</h2>',
      '<p>订单、退款和服务问题可从订单详情或本站公开的客服渠道咨询。个人信息处理说明及权利渠道请查阅本站正式隐私政策和运营者公开资料。</p>'
    ].join('')
  }
]

// Intentionally narrower than the HTML reader. Only known formatting and spaces
// count as blank; preserve media, tables, attribute-bearing and unfamiliar markup.
// Same token grammar as the SQL seed (ECMAScript Unicode properties / MySQL ICU).
export const blankLegalTokens = String.raw`\p{White_Space}+|&(?:nbsp|#0*160|#x0*a0);|</?(?:p|div|span|strong|b|em|i|u|s|strike|h[1-4]|blockquote)\p{White_Space}*>|<br\p{White_Space}*/?>`
const blankTokens = new RegExp(blankLegalTokens, 'gu')
export const isBlankContent = value => (value ?? '').toLowerCase().replace(blankTokens, '') === ''
