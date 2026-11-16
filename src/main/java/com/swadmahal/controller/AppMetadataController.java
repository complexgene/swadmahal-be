package com.swadmahal.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Public (no-auth) version-check endpoint called by app builds &lt;= 1.0.0+1
 * (which predate the customer-app-version endpoint and the in-app
 * auto-update flow). Those installs are being retired via manual
 * reinstall-from-QR rather than a server-driven prompt, so this always
 * reports "up to date" — kept alive (not deleted/404) purely so old clients
 * don't hit an error on launch. Never remove this endpoint while any
 * pre-1.0.1 install may still be calling it.
 *
 * GET /v1/sastabazaar/meta/app
 */
@RestController
@RequestMapping("/sastabazaar/meta")
public class AppMetadataController {

    @GetMapping("/app")
    public Map<String, Object> getAppMetadata() {
        return Map.of(
            "minimumVersion", 1,
            "maximumVersion", 1
        );
    }
}
