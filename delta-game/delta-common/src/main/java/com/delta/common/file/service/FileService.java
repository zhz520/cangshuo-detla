package com.delta.common.file.service;

import org.springframework.web.multipart.MultipartFile;

public interface FileService {
    String upload(MultipartFile file) throws Exception;

    default String uploadPoster(MultipartFile file) throws Exception { return upload(file); }
}
