-- Only install a missing default. Existing limits (including 1) are operator choices.
-- Canonical order_player has no unique key on (order_id,player_id); retain all history.
SET NAMES utf8mb4;

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'order.max_active_per_player','打手同时接单上限','3','number','订单配置','主打手及已入队协同订单合计'
WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='order.max_active_per_player');
