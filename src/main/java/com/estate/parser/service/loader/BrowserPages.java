package com.estate.parser.service.loader;

import com.codeborne.selenide.Selenide;

import java.util.Map;

final class BrowserPages {
    private BrowserPages() {
    }

    record Response(int status, String url, String body) {
    }

    // fetch() from the open tab: same origin, so the site's anti-bot cookie goes along, and only the HTML
    // comes down (no scripts, ads or images). Redirects are followed; status -1 = network error
    private static final String FETCH_SCRIPT = """
            const done = arguments[arguments.length - 1];
            fetch(arguments[0], {credentials: 'include'})
                .then(r => r.text().then(body => done({status: r.status, url: r.url, body: body})))
                .catch(e => done({status: -1, url: '', body: String(e)}));
            """;

    static Response fetch(String url) {
        Map<String, Object> r = Selenide.executeAsyncJavaScript(FETCH_SCRIPT, url);
        return new Response(((Number) r.get("status")).intValue(), (String) r.get("url"), (String) r.get("body"));
    }
}
