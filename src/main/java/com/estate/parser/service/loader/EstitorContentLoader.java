package com.estate.parser.service.loader;

import com.estate.parser.entity.AdEntity;
import com.estate.parser.repository.AdRepository;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import com.codeborne.selenide.Selenide;
import com.codeborne.selenide.WebDriverRunner;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.openqa.selenium.WebDriverException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.StreamSupport;

import static com.estate.parser.entity.AdEntity.Type.*;

@Service
@Slf4j
@RequiredArgsConstructor
public class EstitorContentLoader implements IContentLoader {

    private final AdRepository adRepository;

    @Value("${estitor.url:https://estitor.com}")
    private String baseUrl;

    // City slugs as in estitor's URLs (city-podgorica)
    @Value("${estitor.cities:podgorica,danilovgrad}")
    private List<String> cities;

    @Override
    public List<String> loadAndSave() {
        try {
            return loadAndSaveAll();
        } finally {
            closeBrowser();
        }
    }

    private List<String> loadAndSaveAll() {
        var searches = new ArrayList<String>();
        for (var purpose : List.of("rent", "sale")) {
            for (var city : cities) {
                searches.add(baseUrl + "/me-en/real-estates/purpose-" + purpose + "/city-" + city.trim().toLowerCase());
            }
        }
        // ad url -> price shown in the search results
        var prices = new LinkedHashMap<String, String>();
        searches.forEach(search -> loadIdsBySearch(search).forEach(prices::putIfAbsent));
        var result = new ArrayList<String>();
        int unchanged = 0;
        for (var e : prices.entrySet()) {
            if (KnownAds.touchIfUnchanged(adRepository, getSourceName(), idOf(e.getKey()), e.getValue())) {
                unchanged++;
                result.add(idOf(e.getKey()));
                continue;
            }
            var ad = loadAdAndSave(e.getKey(), 1);
            if (ad != null) {
                result.add(ad.getSourceId());
            }
        }
        log.info("{} ads in the search, {} unchanged (page not loaded)", prices.size(), unchanged);
        return result;
    }

    private static String idOf(String url) {
        return url.replaceAll(".*/id-(\\d+)/?$", "$1");
    }

    @Override
    public String getSourceName() {
        return "estitor";
    }

    @Override
    public boolean isCanBeDeleted(String sourceId) {
        // null = the page failed to load (e.g. Cloudflare denies this IP): that says nothing about the ad, keep it
        // The ad's URL holds its type and city besides the id, so take it from the DB
        var ad = adRepository.findBySourceIdAndSourceCode(sourceId, getSourceName());
        if (ad == null || ad.getSourceLink() == null) {
            return false;
        }
        var attributesMap = loadAdAttributes(ad.getSourceLink(), 1);
        return attributesMap != null && attributesMap.isEmpty();
    }

    /**
     * Load ad urls from a search, with the price shown in the results (null if none)
     */
    @SneakyThrows
    private Map<String, String> loadIdsBySearch(String urlWithAds) {
        log.info("Start to load by filter: {}", urlWithAds);
        var links = new LinkedHashMap<String, String>();

        int curPage = 1;
        while (curPage >= 1) {
            try {
                var url = urlWithAds + (curPage > 1 ? "/page-" + curPage : "");
                var pageDoc = jsoupGet(url, LOAD_ATTEMPTS);
                if (pageDoc == null) {
                    log.error("Failed to load page {} of {}, stopping", curPage, urlWithAds);
                    break;
                }
                var adElements = pageDoc.select(".estate-card > div > a");
                if (adElements.isEmpty() || !url.equals(pageDoc.location())) {
                    log.info("Last page {} of {}", curPage, url);
                    curPage = -1;
                    continue;
                } else {
                    log.info("Loaded page {} of {}", curPage, url);
                    curPage++;
                }

                var prices = searchPrices(pageDoc);
                adElements.forEach(el -> {
                    var link = baseUrl + el.attr("href");
                    links.putIfAbsent(link, prices.get(idOf(link)));
                });
            } catch (BlockedException e) {
                throw e;
            } catch (Exception e) {
                log.error("Can't load page with ad, goes to sleep 1s: {}", urlWithAds, e);
                Thread.sleep(1000);
            }
        }
        return links;
    }

    // id -> price from the search page's JSON-LD: an Offer per ad with its url and price
    private static Map<String, String> searchPrices(Document pageDoc) {
        var prices = new HashMap<String, String>();
        try {
            for (var script : pageDoc.select("script[type=application/ld+json]")) {
                for (var node : new ObjectMapper().readTree(script.html()).path("@graph")) {
                    if (node.path("@type").isString() && "Offer".equals(node.path("@type").asString()) && node.hasNonNull("price")) {
                        prices.put(idOf(node.path("url").asText()), node.path("price").asText().replaceAll("[^\\d]", ""));
                    }
                }
            }
        } catch (Exception e) {
            log.warn("Can't read prices from the search page {}: {}", pageDoc.location(), e.getMessage());
        }
        return prices;
    }

    @SneakyThrows
    private Map<String, String> loadAdAttributes(String url, int repeats) {
        if (repeats < 0) {
            return null;
        }
        String value;

        try {
            log.info("Loading ad {}", url);
            var doc = jsoupGet(url, LOAD_ATTEMPTS);
            if (doc == null) {
                return null;
            }
            var attributesMap = new LinkedHashMap<String, String>();
            var mapper = new ObjectMapper();
            var jsonLdOpt = doc.select("script[type=application/ld+json]")
                    .stream()
                    .map(Element::html)
                    .filter(text -> text.contains("\"RealEstateListing\""))
                    .findFirst();
            if (jsonLdOpt.isEmpty()) {
                // The page loaded but has no listing: the ad is gone
                log.info("No listing on {} (title '{}')", url, doc.title());
                return attributesMap;
            }
            String jsonLd = jsonLdOpt.get();

            JsonNode root = mapper.readTree(jsonLd);
            JsonNode listing = StreamSupport.stream(root.path("@graph").spliterator(), false)
                    .filter(node -> "RealEstateListing".equals(node.path("@type").asText()))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException("RealEstateListing node not found"));

            JsonNode offer = listing.path("offers");
            JsonNode item = offer.path("itemOffered");


            attributesMap.put("Published", listing.path("datePosted").asText(null));
            attributesMap.put("Updated", listing.path("dateModified").asText(null));

            attributesMap.put("Price", offer.path("price").asText(null));

            attributesMap.put("Area", item.path("floorSize").path("value").asText(null) + "m²");

            attributesMap.put("Rooms", item.path("numberOfRooms").asText(null));

            JsonNode address = item.path("address");
            attributesMap.put("City", address.path("addressLocality").asText(null));

            attributesMap.put("Neighborhood", extractNeighborhoodFromName(listing.path("name").asText(null)));

            attributesMap.put("Type", extractTypeFromName(listing.path("name").asText(null)));

            return attributesMap;
        } catch (BlockedException e) {
            throw e;
        } catch (Exception e) {
            log.error("Can't load ad {}", url, e);
            Thread.sleep(1000);
            return loadAdAttributes(url, repeats - 1);
        }
    }

    private AdEntity loadAdAndSave(String url, int repeats) {
        var id = idOf(url);

        try {
            if (repeats < 0) {
                log.error("Will be not repeat for {}", url);
                return null;
            }
            //TODO Тут что-то не понятное.. Надо посмотреть
            var adEntity = adRepository.findBySourceIdAndSourceCode(id, "estitor");
            var attributesMap = loadAdAttributes(url, 1);
            if (attributesMap == null || attributesMap.isEmpty()) {
                log.error("Attributes is empty for {}. Stun will be skipped, not founded in DB", id);
                return null;
            }

            var lastModifiedStr = Optional.ofNullable(attributesMap.get("Updated"))
                    .orElse(attributesMap.get("Published"));
            var lastModified = switch (lastModifiedStr) {
                case null -> null;
                default -> {
                    try {
                        yield LocalDate.parse(lastModifiedStr, DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ENGLISH));
                    } catch (Exception e) {
                        log.error("Can't parse data {}, {}", id, attributesMap.get("Updated"), e);
                        yield null;
                    }
                }
            };

            if (lastModified != null && lastModified.isBefore(LocalDateTime.now().minusMonths(18).toLocalDate())) {
                log.info("Stun {} is deprecated", id);
                return null;
            }

            if (adEntity == null) {
                adEntity = new AdEntity();
                adEntity.setSourceId(id);
                adEntity.setSourceCode("estitor");
                adEntity.setSourceLink(url);
            }
            adEntity.setCity(attributesMap.get("City"));
            adEntity.setLocation(attributesMap.get("Neighborhood"));
            adEntity.setPrice(attributesMap.get("Price") != null ? attributesMap.get("Price").replaceAll("[^\\d]", "") : null);
            adEntity.setBedrooms(attributesMap.get("Rooms"));
            adEntity.setSize(attributesMap.get("Area") != null ? attributesMap.get("Area").replaceAll("[^\\d]", "") : null);
            adEntity.setLastModified(lastModified == null ? null : lastModified.atStartOfDay());
            adEntity.setType(convertType(attributesMap.get("Type")));
            adRepository.save(adEntity);
            log.info("Save stun {}", id);

            return adEntity;
        } catch (BlockedException e) {
            throw e;
        } catch (Exception e) {
            log.error("Can't save stun {}", id, e);
            return null;
        }
    }

    private AdEntity.Type convertType(String type) {
        if (StringUtils.containsIgnoreCase(type, "Sale")) {
            if (StringUtils.containsIgnoreCase(type, "Office")) {
                return COMMERCIAL_FOR_SALE;
            }
            if (StringUtils.containsIgnoreCase(type, "House")) {
                return HOUSE_FOR_SALE;
            }
            if (StringUtils.containsIgnoreCase(type, "Apartment") || StringUtils.containsIgnoreCase(type, "Studio")) {
                return APARTMENT_FOR_SALE;
            }
            if (StringUtils.containsIgnoreCase(type, "Land")) {
                return LAND_FOR_SALE;
            }
        }

        if (StringUtils.containsIgnoreCase(type, "Rent")) {
            if (StringUtils.containsIgnoreCase(type, "Office")) {
                return COMMERCIAL_LONG_TERM_RENTAL;
            }
            if (StringUtils.containsIgnoreCase(type, "Apartment") || StringUtils.containsIgnoreCase(type, "Studio")) {
                return APARTMENT_LONG_TERM_RENTAL;
            }
            if (StringUtils.containsIgnoreCase(type, "House")) {
                return HOUSE_LONG_TERM_RENTAL;
            }
            if (StringUtils.containsIgnoreCase(type, "Land")) {
                return LAND_LONG_TERM_RENTAL;
            }
        }
        return OTHER;
    }

    private long lastRequestTime = 0;
    // Slower than realitica: at ~1 request/s Cloudflare escalated its check every 30-60 pages
    private static final long RATE_LIMIT_MS = 3000;
    private static final long RATE_LIMIT_JITTER_MS = 1000;
    private static final long CHALLENGE_TIMEOUT_MS = 30_000;

    // the first page of a session also spends one on passing the Cloudflare check
    private static final int LOAD_ATTEMPTS = 4;

    /**
     * Load a page through the browser (estitor.com is behind Cloudflare, a plain HTTP client gets 403).
     * The browser passes the Cloudflare check once by opening a page; then pages are fetched from that tab with
     * fetch(), which carries the Cloudflare cookie and downloads only the HTML.
     * A 404 page is returned as is: past the last search page and for a removed ad estitor answers "Page Not Found".
     * The document's location is the final URL (after redirects). Null if the page could not be loaded,
     * including when Cloudflare denies this IP.
     */
    @SneakyThrows
    private synchronized Document jsoupGet(String url, int attempts) {
        if (attempts <= 0) {
            log.error("Exceeded max attempts to load page {}", url);
            return null;
        }

        long wait = lastRequestTime + RATE_LIMIT_MS + (long) (Math.random() * RATE_LIMIT_JITTER_MS) - System.currentTimeMillis();
        if (wait > 0) {
            Thread.sleep(wait);
        }
        lastRequestTime = System.currentTimeMillis();

        try {
            if (!WebDriverRunner.hasWebDriverStarted() || !WebDriverRunner.url().startsWith(baseUrl)) {
                if (!passChallenge(url)) {
                    return null;
                }
                return jsoupGet(url, attempts - 1);
            }

            var response = BrowserPages.fetch(url);
            var html = response.body();
            // Cloudflare "Access denied": this IP is blocked, retrying won't help
            if (html.contains("cf-error-details")) {
                log.error("Cloudflare denies access to {} from this IP", url);
                return null;
            }
            // No Cloudflare cookie yet or it expired: pass the check again by opening the page
            if (isChallenge(html)) {
                log.info("Cloudflare check for {}, passing it in the browser (attempts left: {})", url, attempts - 1);
                if (!passChallenge(url)) {
                    return null;
                }
                return jsoupGet(url, attempts - 1);
            }
            if (response.status() != 200 && response.status() != 404) {
                log.warn("HTTP {} for {}, retrying (attempts left: {})", response.status(), url, attempts - 1);
                Thread.sleep(5_000);
                return jsoupGet(url, attempts - 1);
            }
            return Jsoup.parse(html, response.url());
        } catch (WebDriverException e) {
            log.warn("Browser failed on {}, restarting it (attempts left: {}): {}", url, attempts - 1, e.getClass().getSimpleName());
            Selenide.closeWebDriver();
            Thread.sleep(5_000);
            return jsoupGet(url, attempts - 1);
        }
    }

    // Open the page in the tab: the Cloudflare check solves itself and sets its cookie.
    // false = Cloudflare denies this IP
    @SneakyThrows
    private boolean passChallenge(String url) {
        Selenide.open(url);
        var html = WebDriverRunner.source();
        long deadline = System.currentTimeMillis() + CHALLENGE_TIMEOUT_MS;
        while (isChallenge(html) && System.currentTimeMillis() < deadline) {
            Thread.sleep(250);
            html = WebDriverRunner.source();
        }
        if (html.contains("cf-error-details")) {
            log.error("Cloudflare denies access to {} from this IP: '{}'", url, Selenide.title());
            return false;
        }
        // The check did not pass by itself (Cloudflare escalated to an interactive one): stop, don't work around it
        if (isChallenge(html)) {
            throw new BlockedException("Cloudflare check not passed for " + url + ", stopping estitor");
        }
        return true;
    }

    // Cloudflare check page; matched by markup, its title depends on the browser language.
    // (not "challenge-platform": Cloudflare injects that script into normal pages too)
    private static boolean isChallenge(String html) {
        return html.contains("_cf_chl_opt");
    }

    @Override
    public void closeBrowser() {
        Selenide.closeWebDriver();
    }

    private String extractTypeFromName(String name) {
        if (name == null) {
            return null;
        }

        // "Rent, office space, 115m², Blok 9, Podgorica"
        var parts = name.split(",");

        if (parts.length < 2) {
            return name;
        }

        return parts[0].trim() + " " + parts[1].trim();
    }

    private String extractNeighborhoodFromName(String name) {
        if (name == null) {
            return null;
        }

        // "Rent, office space, 115m², Blok 9, Podgorica"
        var parts = name.split(",");

        if (parts.length < 4) {
            return null;
        }

        return parts[3].trim();
    }
}
