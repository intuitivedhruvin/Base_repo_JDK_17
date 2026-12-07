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
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ReadCacheFilterTest {
    private static final String PATH = "/data/products";
    private final AtomicInteger backendCalls = new AtomicInteger();
    private final FilterChain chain = (req, res) -> {
        backendCalls.incrementAndGet();
        res.setContentType("application/json");
        res.getWriter().write("{\"n\":" + backendCalls.get() + "}");
    };

    private MockHttpServletResponse get(ReadCacheFilter filter, MockHttpServletRequest request) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        return response;
    }

    private MockHttpServletRequest request(String method, String query, String auth) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, PATH);
        request.setQueryString(query);
        if (auth != null) {
            request.addHeader("Authorization", auth);
        }
        return request;
    }

    @Test
    void serves_repeated_anonymous_reads_from_cache() throws Exception {
        ReadCacheFilter filter = new ReadCacheFilter(Set.of(PATH), 60);
        MockHttpServletResponse first = get(filter, request("GET", null, null));
        MockHttpServletResponse second = get(filter, request("GET", null, null));
        assertEquals(1, backendCalls.get());
        assertEquals(first.getContentAsString(), second.getContentAsString());
        assertEquals("application/json", second.getContentType());
    }

    @Test
    void never_caches_filtered_authenticated_or_write_requests() throws Exception {
        ReadCacheFilter filter = new ReadCacheFilter(Set.of(PATH), 60);
        get(filter, request("GET", "barcode=X", null));
        get(filter, request("GET", "barcode=X", null));
        get(filter, request("GET", null, "Bearer token"));
        get(filter, request("GET", null, "Bearer token"));
        get(filter, request("POST", null, null));
        get(filter, request("POST", null, null));
        assertEquals(6, backendCalls.get());
    }

    @Test
    void does_nothing_when_disabled() throws Exception {
        ReadCacheFilter filter = new ReadCacheFilter(Set.of(PATH), 0);
        get(filter, request("GET", null, null));
        get(filter, request("GET", null, null));
        assertEquals(2, backendCalls.get());
    }
}
