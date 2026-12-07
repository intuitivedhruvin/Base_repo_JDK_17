/*
 * Copyright (c) 2020-2024 The Trebol eCommerce Project
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy of this software
 * and associated documentation files (the "Software"), to deal in the Software without restriction,
 * including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense,
 * and/or sell copies of the Software, and to permit persons to whom the Software is furnished
 * to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all copies or substantial
 * portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED,
 * INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A
 * PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT
 * HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION
 * OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE
 * SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */

package org.trebol.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Short-lived, per-instance cache for anonymous, unfiltered GET requests to read-mostly endpoints
 * (product catalog, categories, store info). Under load these are the same query repeated thousands
 * of times per second; caching them for a few seconds keeps that load off the database.
 * Filtered queries, authenticated requests and all writes always reach the database.
 * Runs after the Spring Security filter chain, so security and CORS headers are still applied.
 */
@Component
public class ReadCacheFilter
    extends OncePerRequestFilter {
    private final Set<String> paths;
    private final long ttlMillis;
    private final Map<String, CachedResponse> cache = new ConcurrentHashMap<>();

    public ReadCacheFilter(
        @Value("${trebol.read-cache.paths:}") Set<String> paths,
        @Value("${trebol.read-cache.ttl-seconds:0}") long ttlSeconds
    ) {
        this.paths = paths;
        this.ttlMillis = ttlSeconds * 1000;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return ttlMillis <= 0
            || !"GET".equals(request.getMethod())
            || request.getQueryString() != null
            || request.getHeader(HttpHeaders.AUTHORIZATION) != null
            || !paths.contains(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
        String key = request.getRequestURI();
        CachedResponse cached = cache.get(key);
        if (cached != null && cached.expiresAt > System.currentTimeMillis()) {
            response.setContentType(cached.contentType);
            response.setContentLength(cached.body.length);
            response.getOutputStream().write(cached.body);
            return;
        }
        ContentCachingResponseWrapper wrapper = new ContentCachingResponseWrapper(response);
        chain.doFilter(request, wrapper);
        if (wrapper.getStatus() == HttpServletResponse.SC_OK) {
            cache.put(key, new CachedResponse(
                wrapper.getContentAsByteArray(),
                wrapper.getContentType(),
                System.currentTimeMillis() + ttlMillis));
        }
        wrapper.copyBodyToResponse();
    }

    private record CachedResponse(byte[] body, String contentType, long expiresAt) {
    }
}
