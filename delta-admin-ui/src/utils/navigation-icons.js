import {
  ArrowRight, Avatar, Box, ChatDotRound, CircleCheck, Clock, DataAnalysis, Goods, Link,
  List, Lock, Medal, Menu, Money, Odometer, Picture, Present, Setting, Star, Switch, Tickets,
  User, Wallet, Warning
} from '@element-plus/icons-vue'

// Route metadata stays serializable. Resolve only the icons used by navigation,
// in the shells that actually display it (not on the login path).
const icons = {
  ArrowRight, Avatar, Box, ChatDotRound, CircleCheck, Clock, DataAnalysis, Goods, Link,
  List, Lock, Medal, Menu, Money, Odometer, Picture, Present, Setting, Star, Switch, Tickets,
  User, Wallet, Warning
}
export const navigationIcon = icon => typeof icon === 'string' ? icons[icon] || Menu : icon
