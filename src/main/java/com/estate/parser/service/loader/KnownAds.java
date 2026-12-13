package com.estate.parser.service.loader;

import com.estate.parser.entity.AdEntity;
import com.estate.parser.repository.AdRepository;

import java.time.OffsetDateTime;

final class KnownAds {
    private KnownAds() {
    }

    /**
     * An ad already in the DB whose price in the search results is the same: its page is not loaded again
     * (saves traffic). It is marked as seen, so the weekly cleanup does not check it.
     * false = new ad or the price changed (or the search shows no price): load its page.
     */
    static boolean touchIfUnchanged(AdRepository adRepository, String sourceCode, String id, String searchPrice) {
        if (searchPrice == null || searchPrice.isEmpty()) {
            return false;
        }
        AdEntity ad = adRepository.findBySourceIdAndSourceCode(id, sourceCode);
        if (ad == null || !searchPrice.equals(ad.getPrice())) {
            return false;
        }
        ad.setUpdated(OffsetDateTime.now());
        adRepository.save(ad);
        return true;
    }
}
