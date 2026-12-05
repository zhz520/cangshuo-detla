package com.delta.common.sms.service.impl;

import cn.hutool.core.map.MapUtil;
import com.alibaba.fastjson2.JSON;
import com.aliyun.dysmsapi20170525.Client;
import com.aliyun.dysmsapi20170525.models.SendSmsRequest;
import com.aliyun.dysmsapi20170525.models.SendSmsResponse;
import com.aliyun.teaopenapi.models.Config;
import com.delta.common.exception.BusinessException;
import com.delta.common.sms.service.AliyunSmsService;
import com.delta.common.sms.service.SmsGatewayClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Map;

@Slf4j
@Service
public class AliyunSmsServiceImpl implements AliyunSmsService {

    @Override
    public void sendTemplate(String endpoint,
                             String accessKeyId,
                             String accessKeySecret,
                             String signName,
                             String templateCode,
                             String phoneNumber,
                             Map<String, String> templateParams) {
        try {
            if(!"dysmsapi.aliyuncs.com".equals(endpoint)) throw new BusinessException(400,"短信服务地址无效");
            Config config = new Config()
                    .setAccessKeyId(accessKeyId)
                    .setAccessKeySecret(accessKeySecret);
            config.setEndpoint(endpoint);

            Client client = new Client(config);
            SendSmsRequest request = new SendSmsRequest()
                    .setPhoneNumbers(phoneNumber)
                    .setSignName(signName)
                    .setTemplateCode(templateCode);
            if (!MapUtil.emptyIfNull(templateParams).isEmpty()) {
                request.setTemplateParam(JSON.toJSONString(templateParams));
            }

            SendSmsResponse response = client.sendSms(request);
            String code = response.getBody() != null ? response.getBody().getCode() : null;
            if (code == null || code.isBlank()) throw new SmsGatewayClient.SmsGatewayUnknownException("短信发送结果待确认");
            if (!"OK".equalsIgnoreCase(code)) {
                log.warn("aliyun sms provider rejected the send");
                throw new SmsGatewayClient.SmsGatewayRejectedException("短信供应商拒绝受理");
            }
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("aliyun sms send error, type={}",e.getClass().getSimpleName());
            throw new SmsGatewayClient.SmsGatewayUnknownException("短信发送结果待确认");
        }
    }
}
