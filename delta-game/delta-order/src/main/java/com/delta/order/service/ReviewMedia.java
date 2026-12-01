package com.delta.order.service;

import com.delta.common.customer.BuyerPrivacy;
import com.delta.common.exception.BusinessException;
import com.delta.common.utils.ImageListUtils;

public final class ReviewMedia {
    private ReviewMedia() {}

    public static String normalize(String raw) {
        String media = ImageListUtils.normalizeLocal(raw, 9);
        if (media != null) {
            for (String path : media.split(",")) {
                if (BuyerPrivacy.publicAvatar(path) == null) {
                    throw new BusinessException(400, "请使用当前站点上传的评价图片");
                }
            }
        }
        return media;
    }
}
