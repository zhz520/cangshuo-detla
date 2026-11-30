// Importing routes get the original promise API, Chinese locale and portal
// styles. Merely booting the admin shell does not import the confirmation UI.
import { ElMessageBox } from 'element-plus'
import 'element-plus/es/components/message-box/style/css'
import { installElementService } from './element-app'
installElementService(ElMessageBox)
export { ElMessageBox, ElMessage } from 'element-plus'
