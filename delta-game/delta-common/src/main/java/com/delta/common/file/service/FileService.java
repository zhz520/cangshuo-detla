package com.delta.common.file.service;

import org.springframework.web.multipart.MultipartFile;

public interface FileService {
    String upload(MultipartFile file) throws Exception;

    default String uploadPoster(MultipartFile file) throws Exception { return upload(file); }

    /** Stores validated raw image bytes (e.g., downloaded WeChat avatar) inside the current tenant upload root. */
    default String uploadImageBytes(byte[] bytes, String filename) throws Exception {
        throw new UnsupportedOperationException("uploadImageBytes not supported");
    }
}
