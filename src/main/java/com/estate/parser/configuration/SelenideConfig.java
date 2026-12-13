package com.estate.parser.configuration;

import com.codeborne.selenide.Browsers;
import jakarta.annotation.PostConstruct;
import org.openqa.selenium.chrome.ChromeOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

// realitica.com is behind an AWS WAF JS challenge: pages are loaded with a real Chrome, which solves it.
@Configuration
public class SelenideConfig {

    // Selenium grid URL; empty = a local Chrome window (local dev)
    @Value("${app.selenide.remote:}")
    private String remote;

    // Ads and analytics on the pages: not needed for parsing, only traffic. WAF/Cloudflare checks are not blocked
    private static final List<String> BLOCKED_HOSTS = List.of(
            "*.doubleclick.net", "*.googlesyndication.com", "*.googleadservices.com", "*.googletagservices.com",
            "*.googletagmanager.com", "*.google-analytics.com", "adservice.google.com", "*.adnxs.com",
            "*.facebook.net", "*.facebook.com", "*.criteo.com", "*.criteo.net", "*.taboola.com", "*.outbrain.com",
            "*.sharethis.com");

    @PostConstruct
    public void init() {
        com.codeborne.selenide.Configuration.browser = Browsers.CHROME;
        com.codeborne.selenide.Configuration.browserSize = "1366x768";
        com.codeborne.selenide.Configuration.timeout = 30_000;
        com.codeborne.selenide.Configuration.pageLoadTimeout = 60_000;
        com.codeborne.selenide.Configuration.screenshots = false;
        com.codeborne.selenide.Configuration.savePageSource = false;
        // headless Chrome is more likely to be flagged by the WAF
        com.codeborne.selenide.Configuration.headless = false;
        // we only read the HTML, don't wait for images/ads/analytics
        com.codeborne.selenide.Configuration.pageLoadStrategy = "eager";

        var options = new ChromeOptions();
        // no images: less traffic, we only read the HTML
        options.setExperimentalOption("prefs", Map.of("profile.managed_default_content_settings.images", 2));
        options.addArguments("--blink-settings=imagesEnabled=false");
        // A fresh Chrome profile downloads ~40 MB in the background (models, components, Safe Browsing lists)
        options.addArguments("--disable-background-networking", "--disable-component-update",
                "--disable-features=OptimizationGuideModelDownloading,OptimizationHintsFetching,OptimizationTargetPrediction,OptimizationHints,MediaRouter",
                "--safebrowsing-disable-auto-update", "--disable-sync", "--disable-default-apps",
                "--disable-domain-reliability", "--no-first-run", "--metrics-recording-only");
        options.addArguments("--host-resolver-rules=" + BLOCKED_HOSTS.stream()
                .map(h -> "MAP " + h + " ~NOTFOUND")
                .collect(Collectors.joining(", ")));
        com.codeborne.selenide.Configuration.browserCapabilities = options;

        if (!remote.isBlank()) {
            com.codeborne.selenide.Configuration.remote = remote;
        }
    }
}
