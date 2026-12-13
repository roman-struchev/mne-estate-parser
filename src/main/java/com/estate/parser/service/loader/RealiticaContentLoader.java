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
import org.jsoup.parser.Tag;
import org.openqa.selenium.WebDriverException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

import static com.estate.parser.entity.AdEntity.Type.*;

@Service
@Slf4j
@RequiredArgsConstructor
public class RealiticaContentLoader implements IContentLoader {

    private final AdRepository adRepository;

    @Value("${realitica.url}")
    private String baseUrl;

    @Value("${realitica.cities:}")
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
        var searchesByCitiesAndAreas = loadSearchesByCitiesAndAreas(baseUrl + "/rentals/Montenegro/", null);
        var searches = extractFlatSearchUrlList(searchesByCitiesAndAreas);
        // id -> price shown in the search results
        var prices = new LinkedHashMap<String, String>();
        searches.forEach(search -> loadIdsBySearch(search).forEach(prices::putIfAbsent));
        var result = new ArrayList<String>();
        int unchanged = 0;
        for (var e : prices.entrySet()) {
            if (KnownAds.touchIfUnchanged(adRepository, getSourceName(), e.getKey(), e.getValue())) {
                unchanged++;
                result.add(e.getKey());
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

    // "€1.250" -> "1250", as the ad's page price is stored
    private static String normalizePrice(String price) {
        return price == null ? null : price.replace("€", "").replace(".", "").trim();
    }

    @Override
    public String getSourceName() {
        return "realitica";
    }

    @Override
    public boolean isCanBeDeleted(String sourceId) {
        // null = the page failed to load: that says nothing about the ad, keep it
        var attributesMap = loadAdAttributes(sourceId);
        return attributesMap != null && attributesMap.isEmpty();
    }

    /**
     * Recursively collect urls of search urls
     *
     * @param rootUrl
     * @param city
     * @return
     */
    @SneakyThrows
    private Map<String, Object> loadSearchesByCitiesAndAreas(String rootUrl, String city) {
        var searches = new LinkedHashMap<String, Object>();
        var pageDoc = jsonpGetWrapper(rootUrl, LOAD_ATTEMPTS);
        var areasElements = pageDoc.select("#search_col2 span.geosel");

        if (city != null) {
            searches.put("All-Rental", "https://www.realitica.com/index.php?for=DuziNajam&lng=en&opa=" + city);
            searches.put("All-Sale", "https://www.realitica.com/index.php?for=Prodaja&lng=en&opa=" + city);
        }
        for (var element : areasElements) {
            String text = element.text();
            if (StringUtils.isEmpty(text)) {
                continue;
            }
            String current = text.split(" \\(")[0].trim().replace(" ", "+");

            if (city == null && !cities.isEmpty() && cities.stream()
                    .map(c -> c.trim().replace(" ", "+").toLowerCase())
                    .noneMatch(current.toLowerCase()::startsWith)) {
                log.info("Skip city {} by filter", current);
                continue;
            }

            var linkToChild = element.child(0).attr("href");
            if (element.child(0).childNodeSize() > 1) {
                Map<String, Object> searchesInternal = loadSearchesByCitiesAndAreas(linkToChild, city == null ? current : city);
                searches.put(current, searchesInternal);
            } else if (city == null) {
                searches.put(current + "-Rental", "https://www.realitica.com/index.php?for=DuziNajam&lng=en&opa=" + current);
                searches.put(current + "-Sale", "https://www.realitica.com/index.php?for=Prodaja&lng=en&opa=" + current);
            } else {
                searches.put(current + "-Rental", "https://www.realitica.com/index.php?for=DuziNajam&lng=en&opa=" + city + "&cty=" + current);
                searches.put(current + "-Sale", "https://www.realitica.com/index.php?for=Prodaja&lng=en&opa=" + city + "&cty=" + current);
            }
        }
        return searches;
    }

    /**
     * recursively collect urls for ad
     *
     * @param searches
     * @return
     */
    private List<String> extractFlatSearchUrlList(Map<String, Object> searches) {
        var result = new ArrayList<String>();
        for (var e : searches.entrySet()) {
            if (e.getValue() instanceof String) {
                result.add((String) e.getValue());
            } else if (e.getValue() instanceof Map) {
                var resultInternal = extractFlatSearchUrlList((Map) e.getValue());
                result.addAll(resultInternal);
            }
        }
        return result;
    }

    /**
     * Load ids of ads from a search, with the price shown in the results (null if none)
     */
    @SneakyThrows
    private Map<String, String> loadIdsBySearch(String urlWithAds) {
        log.info("Start to load by filter: {}", urlWithAds);
        var ids = new LinkedHashMap<String, String>();

        int curPage = 0;
        while (curPage >= 0) {
            try {
                var url = urlWithAds + "&cur_page=" + curPage;
                var pageDoc = jsonpGetWrapper(url, LOAD_ATTEMPTS);
                if (pageDoc == null) {
                    log.error("Failed to load page {} of {}, stopping", curPage + 1, urlWithAds);
                    break;
                }
                var adElements = pageDoc.select("div.thumb_div > a");
                if (adElements.isEmpty()) {
                    log.info("Last page {} of {}", curPage + 1, urlWithAds);
                    curPage = -1;
                    continue;
                } else {
                    log.info("Loaded page {} of {}", curPage + 1, urlWithAds);
                    curPage++;
                }

                for (var el : adElements) {
                    var link = el.attr("href");
                    if (!link.startsWith("https://www.realitica.com/en/listing/")) {
                        continue;
                    }
                    // the card text next to the photo: "3 bedrooms, 101 m2, <strong>€1.250</strong>"
                    var card = el.parent().nextElementSibling();
                    var price = card == null ? null : card.select("strong").stream()
                            .map(Element::text)
                            .filter(t -> t.contains("€"))
                            .findFirst()
                            .map(RealiticaContentLoader::normalizePrice)
                            .orElse(null);
                    ids.putIfAbsent(link.replace("https://www.realitica.com/en/listing/", ""), price);
                }
            } catch (BlockedException e) {
                throw e;
            } catch (Exception e) {
                log.error("Can't load page {} of {}, stopping: {}", curPage + 1, urlWithAds, e.getMessage());
                break;
            }
        }
        return ids;
    }

    /**
     * attributesMap = {LinkedHashMap@7973}  size = 16
     * "Type" -> "Apartment Long Term Rental"
     * "District" -> "Podgorica"
     * "Location" -> "Masline"
     * "Address" -> "Masline, Podgorica, Crna Gora"
     * "Price" -> "€450"
     * "Bedrooms" -> "2"
     * "Living Area" -> "90 m"
     * "Description" -> "For rent a two bedroom apartment in house in Masline, area of 90m2, air conditioned.The yard is fenced and cultivated.Monthly rental price is € 450"
     * "More info at" -> ""
     * "Listed by" -> ""
     * "Registration number" -> "www.freshestate.me - facebook.com/FreshEstateMontenegro/"
     * "Mobile" -> "Mobitel Izdavanje Podgorica Alisa +382 69 355 898; Prodaja kuca i placeva Pg,Dg Zoran +382 69 274 699, sjever CG Darko +382 69 120 052, Primorje Miloš +382 69 022 070, Vladimir +382 69 355 886, office +382 69 223 514 - www.freshestate.me - www.Freshestate.me - We're multi language speaking stuff, contact us on @, Viber, WhatsApp, Facebook, Instagram and visit our offices and our site."
     * "Phone" -> "Telefon Prodaja stanova Podgorica Darko +382 69 120 052, Mirko +382 67 260 336; Aleksandar +382 69 372 006; Vladimir +382 69 372 007; Marijana + 382 69 372 009; Nikola +382 69 372 066; Tamara +382 69 372 116 ; Primorje Miloš +382 67 207 047, Vlado +382 67 260 391 ; office +382 69 223 514 - www.freshestate.me - We are multi language speaking stuff - Eng+382 67 207 047 - Tur+382 69 355 898 - Rus+382 69 355 886 - contact us on @, Viber, WhatsApp, Facebook, Instagram and visit our offices and our site."
     * "Listing ID" -> "2238224 (15098)"
     * "Last Modified" -> "6 Oct, 2020"
     * "Tags" -> ""
     *
     * @param id
     * @return
     * @throws IOException
     */
    @SneakyThrows
    private Map<String, String> loadAdAttributes(String id) {
        try {
            log.info("Loading ad {}", id);

            var doc = jsonpGetWrapper(baseUrl + "/en/listing/" + id, LOAD_ATTEMPTS);
            if (doc == null) {
                return null;
            }
            var attributesMap = new LinkedHashMap<String, String>();

            var parentElements = doc.select("div");
            for (Element parentElement : parentElements) {
                var nodes = parentElement.childNodes();
                for (int i = 0; i < nodes.size(); i++) {
                    var node = nodes.get(i);
                    if (node instanceof Element) {
                        Element el = (Element) node;
                        if (Tag.valueOf("strong").equals(el.tag()) && i < nodes.size() - 1 && nodes.get(i + 1).toString().startsWith(": ")) {
                            attributesMap.put(el.text(), nodes.get(i + 1).toString().replace(":", "").trim());
                        }
                    }
                }
            }
            return attributesMap;
        } catch (BlockedException e) {
            throw e;
        } catch (Exception e) {
            log.error("Can't load ad {}", id, e);
            return null;
        }
    }

    /**
     * load and save ad by id to db
     *
     * @param id
     * @param repeats
     */
    private AdEntity loadAdAndSave(String id, int repeats) {
        try {
            if (repeats < 0) {
                log.error("Will be not repeat for {}", id);
                return null;
            }

            var adEntity = adRepository.findBySourceIdAndSourceCode(id, "realitica");
            var attributesMap = loadAdAttributes(id);
            if (attributesMap == null || attributesMap.isEmpty()) {
                log.error("Attributes is empty for {}. Stun will be skipped, not founded in DB", id);
                return null;
            }

            var lastModifiedStr = attributesMap.get("Last Modified");
            var lastModified = switch (lastModifiedStr) {
                case null -> null;
                default -> {
                    try {
                        yield LocalDate.parse(lastModifiedStr, DateTimeFormatter.ofPattern("d MMM, yyyy", Locale.ENGLISH));
                    } catch (Exception e) {
                        log.error("Can't parse data {}, {}", id, attributesMap.get("Last Modified"), e);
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
                adEntity.setSourceCode("realitica");
                adEntity.setSourceLink(baseUrl + "/en/listing/" + id);
            }
            adEntity.setCity(attributesMap.get("District"));
            adEntity.setLocation(attributesMap.get("Location"));
            adEntity.setPrice(normalizePrice(attributesMap.get("Price")));
            adEntity.setBedrooms(attributesMap.get("Bedrooms"));
            adEntity.setSize(attributesMap.get("Living Area") != null ? StringUtils.strip(attributesMap.get("Living Area"), "m").trim() : null);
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
        return switch (type) {
            case "Apartment For Sale" -> APARTMENT_FOR_SALE;
            case "Apartment Long Term Rental", "Room Long Term Rental" -> APARTMENT_LONG_TERM_RENTAL;
            case "House For Sale" -> HOUSE_FOR_SALE;
            case "House Long Term Rental" -> HOUSE_LONG_TERM_RENTAL;
            case "Land For Sale", "Agricultural Land For Sale" -> LAND_FOR_SALE;
            case "Land Long Term Rental" -> LAND_LONG_TERM_RENTAL;
            case "Residential Lot For Sale" -> RESIDENTIAL_FOR_SALE;
            case "Residential Lot Long Term Rental" -> RESIDENTIAL_LONG_TERM_RENTAL;
            case "Commercial Property For Sale", "Hotel For Sale", "Campground For Sale" -> COMMERCIAL_FOR_SALE;
            case "Commercial Property Long Term Rental", "Hotel Long Term Rental" -> COMMERCIAL_LONG_TERM_RENTAL;
            case "Garage For Sale" -> GARAGE_FOR_SALE;
            case "Garage Long Term Rental" -> GARAGE_LONG_TERM_RENTAL;
            default -> OTHER;
        };
    }


    private long lastRequestTime = 0;
    // Pause between page loads, counted from the start of the previous load (so the load time itself is included)
    private static final long RATE_LIMIT_MS = 1000;
    private static final long RATE_LIMIT_JITTER_MS = 500;
    private static final int LOAD_ATTEMPTS = 5;
    // Extra pause before each retry after an error page, on top of the rate limit
    private static final long[] RETRY_PAUSES_MS = {0, 5_000, 15_000, 45_000};
    private static final long CHALLENGE_TIMEOUT_MS = 30_000;
    private static final long BLOCKED_PAUSE_MS = 5 * 60 * 1000;

    /**
     * Load a page through the browser (realitica.com answers plain HTTP clients with an AWS WAF JS challenge).
     * The browser passes the challenge once by opening a page; then pages are fetched from that tab with fetch(),
     * which carries the WAF cookie and downloads only the HTML: no scripts, ads or other page resources.
     * Returns null if the page could not be loaded.
     */
    @SneakyThrows
    private synchronized Document jsonpGetWrapper(String url, int attempts) {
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
                passChallenge(url);
                return jsonpGetWrapper(url, attempts - 1);
            }

            var response = BrowserPages.fetch(url);
            int status = response.status();
            var html = response.body();

            // No WAF cookie yet or it expired: pass the check again by opening the page
            if (status == 202 || isChallenge(html)) {
                log.info("WAF check for {}, passing it in the browser (attempts left: {})", url, attempts - 1);
                passChallenge(url);
                return jsonpGetWrapper(url, attempts - 1);
            }
            if (html.contains("The request could not be satisfied") || html.contains("Request blocked")) {
                log.warn("CloudFront blocked {}, sleeping {} min (attempts left: {})", url, BLOCKED_PAUSE_MS / 60000, attempts - 1);
                Thread.sleep(BLOCKED_PAUSE_MS);
                return jsonpGetWrapper(url, attempts - 1);
            }
            // realitica answers ~1 in 4 requests with an empty error (404, sometimes 503). A single one passes on the
            // next request; they also come in streaks of up to ~40 s, which the growing pause waits out
            if (status != 200) {
                // no pause after the last attempt: there is no retry to wait for
                long backoff = attempts > 1 ? RETRY_PAUSES_MS[Math.min(LOAD_ATTEMPTS - attempts, RETRY_PAUSES_MS.length - 1)] : 0;
                log.info("HTTP {} for {}, retrying in +{} ms (attempts left: {})", status, url, backoff, attempts - 1);
                Thread.sleep(backoff);
                return jsonpGetWrapper(url, attempts - 1);
            }
            // Any other non-realitica page would read as a deleted ad, so it must not get through
            if (!html.contains("rea_confirmDelete")) {
                log.warn("Not a realitica page for {} (text '{}'), retrying (attempts left: {})", url,
                        StringUtils.abbreviate(Jsoup.parse(html).text(), 200), attempts - 1);
                Thread.sleep(5_000);
                return jsonpGetWrapper(url, attempts - 1);
            }
            return Jsoup.parse(html, response.url());
        } catch (WebDriverException e) {
            log.warn("Browser failed on {}, restarting it (attempts left: {}): {}", url, attempts - 1, e.getClass().getSimpleName());
            Selenide.closeWebDriver();
            Thread.sleep(5_000);
            return jsonpGetWrapper(url, attempts - 1);
        }
    }

    // Open the page in the tab: the WAF check solves itself and sets its cookie
    @SneakyThrows
    private void passChallenge(String url) {
        Selenide.open(url);
        var html = WebDriverRunner.source();
        long deadline = System.currentTimeMillis() + CHALLENGE_TIMEOUT_MS;
        while (isChallenge(html) && System.currentTimeMillis() < deadline) {
            Thread.sleep(250);
            html = WebDriverRunner.source();
        }
        // A CAPTCHA means the WAF has flagged us: stop the whole run instead of hammering it
        if (isChallenge(html) && html.toLowerCase().contains("captcha")) {
            throw new BlockedException("realitica asks for a CAPTCHA on " + url + ", stopping");
        }
        if (isChallenge(html)) {
            log.warn("WAF check not passed for {}, restarting browser", url);
            Selenide.closeWebDriver();
        }
    }

    static class BlockedException extends RuntimeException {
        BlockedException(String message) {
            super(message);
        }
    }

    private static boolean isChallenge(String html) {
        return html.contains("gokuProps") || html.contains("awsWafCookieDomainList");
    }

    @Override
    public void closeBrowser() {
        Selenide.closeWebDriver();
    }
}
