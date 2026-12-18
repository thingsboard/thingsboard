// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.config;

import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.filter.ShallowEtagHeaderFilter;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.Date;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.http.HttpHeaders.ACCEPT_ENCODING;
import static org.springframework.http.HttpHeaders.CACHE_CONTROL;
import static org.springframework.http.HttpHeaders.CONTENT_ENCODING;
import static org.springframework.http.HttpHeaders.ETAG;
import static org.springframework.http.HttpHeaders.IF_MODIFIED_SINCE;
import static org.springframework.http.HttpHeaders.IF_NONE_MATCH;
import static org.springframework.http.HttpHeaders.LAST_MODIFIED;
import static org.springframework.http.HttpHeaders.RANGE;
import static org.springframework.http.HttpHeaders.VARY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

/**
 * Loads the real thingsboard.yml, so the test fails if its static resource chain and cache keys stop binding again.
 */
@SpringBootTest(classes = StaticResourceCompressionTest.WebMvcConfig.class, properties = "spring.config.name=thingsboard")
public class StaticResourceCompressionTest {

    private static final byte[] JS = "console.log('ThingsBoard');\n".repeat(100).getBytes(StandardCharsets.UTF_8);
    private static final byte[] JS_GZ = gzip(JS);
    private static final byte[] CSS = "@font-face { src: url(font.woff2); }\n".getBytes(StandardCharsets.UTF_8);
    // any time will do: the files below get it
    private static final Instant UI_FILES_TIME = Instant.parse("2026-01-02T03:04:05Z");

    @TempDir
    static Path webRoot;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private FilterRegistrationBean<WebConfig.HashedUiFileErrorFilter> hashedUiFileErrorFilter;

    private MockMvc mvc;

    @DynamicPropertySource
    static void staticLocations(DynamicPropertyRegistry registry) {
        registry.add("spring.web.resources.static-locations", () -> webRoot.toUri().toString());
    }

    @BeforeAll
    static void createStaticFiles() throws IOException {
        Files.write(webRoot.resolve("main.js"), JS);
        Files.write(webRoot.resolve("main.js.gz"), JS_GZ);
        Files.write(webRoot.resolve("styles.css"), CSS);
        Files.write(webRoot.resolve("font.woff2"), new byte[]{1, 2, 3});
        Files.write(webRoot.resolve("main-ABCD1234.js"), JS);
        Files.write(webRoot.resolve("main-ABCD1234.js.gz"), JS_GZ);
        Files.createDirectories(webRoot.resolve("assets"));
        Files.write(webRoot.resolve("assets/logo-ABCD1234.svg"), new byte[]{4, 5, 6});
        try (Stream<Path> files = Files.walk(webRoot)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                Files.setLastModifiedTime(file, FileTime.from(UI_FILES_TIME));
            }
        }
    }

    @BeforeEach
    void setUpMockMvc() {
        FilterRegistrationBean<ShallowEtagHeaderFilter> etagFilter = new ThingsboardSecurityConfiguration().buildEtagFilter();
        mvc = webAppContextSetup(webApplicationContext)
                .addFilter(etagFilter.getFilter(), etagFilter.getUrlPatterns().toArray(String[]::new))
                .addFilter(hashedUiFileErrorFilter.getFilter())
                .build();
    }

    @Test
    public void servesPrebuiltGzipWhenClientAcceptsIt() throws Exception {
        mvc.perform(get("/main.js").header(ACCEPT_ENCODING, "gzip, deflate, br"))
                .andExpect(status().isOk())
                .andExpect(header().string(CONTENT_ENCODING, "gzip"))
                .andExpect(header().string(VARY, containsString(ACCEPT_ENCODING)))
                .andExpect(content().contentTypeCompatibleWith("text/javascript"))
                .andExpect(content().bytes(JS_GZ));
    }

    @Test
    public void servesRawFileWhenClientDoesNotAcceptGzip() throws Exception {
        mvc.perform(get("/main.js"))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(CONTENT_ENCODING))
                .andExpect(content().bytes(JS));
    }

    @Test
    public void servesStylesheetUnchanged() throws Exception {
        // the content version strategy would rewrite url(font.woff2) to url(font-<md5>.woff2)
        mvc.perform(get("/styles.css").header(ACCEPT_ENCODING, "gzip"))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(CONTENT_ENCODING))
                .andExpect(content().bytes(CSS));
    }

    @Test
    public void cachesHashedBundleAsImmutable() throws Exception {
        mvc.perform(get("/main-ABCD1234.js").header(ACCEPT_ENCODING, "gzip"))
                .andExpect(status().isOk())
                .andExpect(header().string(CACHE_CONTROL, "max-age=31536000, public, immutable"))
                .andExpect(header().string(CONTENT_ENCODING, "gzip"))
                .andExpect(header().string(VARY, containsString(ACCEPT_ENCODING)))
                .andExpect(header().dateValue(LAST_MODIFIED, UI_FILES_TIME.toEpochMilli()))
                .andExpect(header().doesNotExist(ETAG))
                .andExpect(content().bytes(JS_GZ));
    }

    @Test
    public void leavesCacheControlOfMissingHashedBundleToSecurityHeaders() throws Exception {
        mvc.perform(get("/main-ZZZZ9999.js"))
                .andExpect(status().isNotFound())
                .andExpect(header().doesNotExist(CACHE_CONTROL));
    }

    @Test
    public void doesNotCacheUnsatisfiableRangeOfHashedBundle() throws Exception {
        mvc.perform(get("/main-ABCD1234.js").header(RANGE, "bytes=999999999-"))
                .andExpect(status().isRequestedRangeNotSatisfiable())
                .andExpect(header().string(CACHE_CONTROL, "no-cache"));
    }

    @Test
    public void doesNotCacheErrorStatusOfHashedBundle() throws Exception {
        // ThingsboardErrorResponseHandler answers an exception with setStatus after the handler set the Cache-Control
        MockHttpServletResponse response = new MockHttpServletResponse();
        hashedUiFileErrorFilter.getFilter().doFilter(new MockHttpServletRequest("GET", "/main-ABCD1234.js"), response, (req, res) -> {
            ((HttpServletResponse) res).setHeader(CACHE_CONTROL, "max-age=31536000, public, immutable");
            ((HttpServletResponse) res).setStatus(500);
        });
        assertThat(response.getHeader(CACHE_CONTROL)).isEqualTo("no-cache");
    }

    @Test
    public void treatsHashLikeNameBelowTopLevelAsUnversioned() throws Exception {
        mvc.perform(get("/assets/logo-ABCD1234.svg"))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(CACHE_CONTROL))
                .andExpect(header().exists(ETAG));
    }

    @Test
    public void revalidatesUnversionedFileByContentEtagPerEncoding() throws Exception {
        String rawEtag = mvc.perform(get("/main.js"))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(CACHE_CONTROL))
                .andExpect(header().dateValue(LAST_MODIFIED, UI_FILES_TIME.toEpochMilli()))
                .andReturn().getResponse().getHeader(ETAG);
        String gzipEtag = mvc.perform(get("/main.js").header(ACCEPT_ENCODING, "gzip"))
                .andExpect(status().isOk())
                .andExpect(header().string(CONTENT_ENCODING, "gzip"))
                .andReturn().getResponse().getHeader(ETAG);
        assertThat(rawEtag).isNotNull().startsWith("W/");
        assertThat(gzipEtag).isNotNull().isNotEqualTo(rawEtag);

        mvc.perform(get("/main.js").header(ACCEPT_ENCODING, "gzip").header(IF_NONE_MATCH, gzipEtag))
                .andExpect(status().isNotModified());
        mvc.perform(get("/main.js").header(ACCEPT_ENCODING, "gzip").header(IF_NONE_MATCH, rawEtag))
                .andExpect(status().isOk());
        // a date alone is answered from Last-Modified
        Date filesTime = Date.from(UI_FILES_TIME);
        Date aSecondEarlier = Date.from(UI_FILES_TIME.minusSeconds(1));
        mvc.perform(get("/main.js").header(IF_MODIFIED_SINCE, filesTime))
                .andExpect(status().isNotModified());
        mvc.perform(get("/main.js").header(IF_MODIFIED_SINCE, aSecondEarlier))
                .andExpect(status().isOk());
        // the ETag takes precedence: an unchanged Last-Modified does not hide changed content
        mvc.perform(get("/main.js").header(IF_NONE_MATCH, gzipEtag).header(IF_MODIFIED_SINCE, filesTime))
                .andExpect(status().isOk());
        mvc.perform(get("/main.js").header(IF_NONE_MATCH, rawEtag).header(IF_MODIFIED_SINCE, aSecondEarlier))
                .andExpect(status().isNotModified());
    }

    // not @Configuration: @ComponentScan("org.thingsboard.server") in other tests would pick it up
    @ImportAutoConfiguration({DispatcherServletAutoConfiguration.class, WebMvcAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class})
    @Import(WebConfig.class)
    static class WebMvcConfig {
    }

    private static byte[] gzip(byte[] data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(out)) {
            gzip.write(data);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

}
