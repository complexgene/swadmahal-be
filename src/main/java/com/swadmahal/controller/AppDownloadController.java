package com.swadmahal.controller;

import com.swadmahal.model.AppDownload;
import com.swadmahal.repository.AppDownloadRepository;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.File;

/**
 * Serves the customer APK through the backend (instead of a static nginx
 * alias) purely so each download can be logged — this is the only way to get
 * an exact, durable download count instead of scraping rotating nginx logs.
 */
@RestController
@Slf4j
@RequiredArgsConstructor
public class AppDownloadController {

    private final AppDownloadRepository downloadRepo;

    @Value("${app.apk.customer-path:/var/www/swadmahal-app/swadmahal.apk}")
    private String apkPath;

    @GetMapping("/app/swadmahal.apk")
    public ResponseEntity<Resource> downloadApk(HttpServletRequest request) {
        File file = new File(apkPath);
        if (!file.exists()) {
            return ResponseEntity.notFound().build();
        }

        String ip = request.getHeader("X-Real-IP");
        if (ip == null || ip.isBlank()) ip = request.getRemoteAddr();
        String userAgent = request.getHeader("User-Agent");

        // Android's Chrome downloader issues a Range request first to check
        // if the server supports resuming, then one or more follow-up Range
        // requests for the actual chunks. We deliberately don't advertise
        // Accept-Ranges and always return the full file (no 206) so Chrome
        // falls back to a single plain GET — otherwise one real download
        // logs as 3-6 separate hits, as seen in the raw nginx access logs
        // before this endpoint existed.
        AppDownload entry = new AppDownload();
        entry.setIpAddress(ip);
        entry.setUserAgent(userAgent != null && userAgent.length() > 512 ? userAgent.substring(0, 512) : userAgent);
        downloadRepo.save(entry);
        log.info("[AppDownload] Customer APK downloaded from {}", ip);

        Resource resource = new FileSystemResource(file);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"swadmahal.apk\"")
                .header(HttpHeaders.ACCEPT_RANGES, "none")
                .contentLength(file.length())
                .body(resource);
    }
}
