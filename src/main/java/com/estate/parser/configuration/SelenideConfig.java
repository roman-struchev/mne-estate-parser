package com.estate.parser.configuration;

import com.codeborne.selenide.Browsers;
import jakarta.annotation.PostConstruct;
import org.openqa.selenium.chrome.ChromeOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

import java.util.Map;

// realitica.com is behind an AWS WAF JS challenge: pages are loaded with a real Chrome, which solves it.
@Configuration
public class SelenideConfig {

    // Selenium grid URL; empty = a local Chrome window (local dev)
    @Value("${app.selenide.remote:}")
    private String remote;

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
        options.setExperimentalOption("prefs", Map.of("profile.managed_default_content_settings.images", 2));
        com.codeborne.selenide.Configuration.browserCapabilities = options;

        if (!remote.isBlank()) {
            com.codeborne.selenide.Configuration.remote = remote;
        }
    }
}
