package com.estate.parser.service.loader;

import java.util.regex.Pattern;

final class BrowserPages {
    private BrowserPages() {
    }

    private static final Pattern CHROME_ERROR_CODE = Pattern.compile("\"errorCode\":\"([^\"]*)\"");

    // Chrome's own error page (HTTP error with an empty body, network error): returns its code, or null for a real page
    static String chromeErrorCode(String html) {
        if (!html.contains("main-frame-error") && !html.contains("\"errorCode\"")) {
            return null;
        }
        var m = CHROME_ERROR_CODE.matcher(html);
        return m.find() && !m.group(1).isEmpty() ? m.group(1) : "Chrome error page";
    }
}
