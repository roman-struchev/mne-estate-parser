package com.estate.parser.service.loader;

/**
 * The site asks for more than the browser passes by itself (CAPTCHA, interactive check):
 * the load from this source stops, the block is not worked around.
 */
class BlockedException extends RuntimeException {
    BlockedException(String message) {
        super(message);
    }
}
