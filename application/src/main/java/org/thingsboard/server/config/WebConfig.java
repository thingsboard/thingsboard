// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.web.WebProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.config.annotation.AsyncSupportConfigurer;
import org.springframework.web.servlet.config.annotation.ResourceChainRegistration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.EncodedResourceResolver;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.regex.Pattern;

@Configuration
class WebConfig implements WebMvcConfigurer {

    // Angular outputHashing "all": content-hashed bundles are written to the top level of the UI only
    private static final String CONTENT_HASH = "[A-Z0-9]{8}";
    private static final String EXTENSION = "[a-z0-9]+";
    // the "*" makes the resource handler resolve the file name: a pattern of variables alone leaves no path to resolve
    private static final String HASHED_UI_FILE_PATTERN = "/*-{hash:" + CONTENT_HASH + "}.{extension:" + EXTENSION + "}";
    private static final Pattern HASHED_UI_FILE = Pattern.compile("/[^/]+-" + CONTENT_HASH + "\\." + EXTENSION);

    @Autowired
    private WebProperties webProperties;

    @Value("${server.mvc.async.core-pool-size:10}")
    private int corePoolSize;
    @Value("${server.mvc.async.max-pool-size:50}")
    private int maxPoolSize;
    @Value("${server.mvc.async.queue-capacity:10000}")
    private int queueCapacity;

    @Override
    public void configureAsyncSupport(AsyncSupportConfigurer configurer) {
        var executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(corePoolSize);
        executor.setMaxPoolSize(maxPoolSize);
        executor.setQueueCapacity(queueCapacity);
        executor.setThreadNamePrefix("tb-mvc-async-");
        executor.setAllowCoreThreadTimeOut(true);
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.initialize();
        configurer.setTaskExecutor(executor);
    }

    /**
     * Hashed bundles change name with their content, so they are cached for a year. Every other UI file keeps its
     * name across releases and is served by the default static handler, without a Cache-Control of its own: the
     * security header writers send no-cache (or no-store) and ShallowEtagHeaderFilter adds a content ETag.
     * Last-Modified is the time of the commit that was built: Spring takes it from the file of the application jar,
     * to which the build gives project.build.outputTimestamp. It does not tell two builds of one commit apart and
     * is not later in every deployment, so where there is an ETag, the ETag decides.
     */
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        WebProperties.Resources resources = webProperties.getResources();
        ResourceChainRegistration chain = registry.addResourceHandler(HASHED_UI_FILE_PATTERN)
                .addResourceLocations(resources.getStaticLocations())
                .setCacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable())
                .resourceChain(resources.getChain().isCache());
        if (resources.getChain().isCompressed()) {
            chain.addResolver(new EncodedResourceResolver());
        }
    }

    @Bean
    FilterRegistrationBean<HashedUiFileErrorFilter> hashedUiFileErrorFilter() {
        return new FilterRegistrationBean<>(new HashedUiFileErrorFilter());
    }

    static boolean isHashedUiFile(HttpServletRequest request) {
        return HASHED_UI_FILE.matcher(request.getRequestURI().substring(request.getContextPath().length())).matches();
    }

    /**
     * The resource handler sets the year-long Cache-Control before it parses the Range header or reads the file, and
     * an error response (a 416 for an unsatisfiable range, a 500) keeps it: a shared cache would then serve the error
     * instead of a live bundle for a year.
     */
    static class HashedUiFileErrorFilter extends OncePerRequestFilter {

        @Override
        protected boolean shouldNotFilter(HttpServletRequest request) {
            return !isHashedUiFile(request);
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
            chain.doFilter(request, new HttpServletResponseWrapper(response) {
                // ThingsboardErrorResponseHandler reports errors with setStatus, not sendError
                @Override
                public void setStatus(int sc) {
                    if (sc >= 400) {
                        revalidate();
                    }
                    super.setStatus(sc);
                }

                @Override
                public void sendError(int sc) throws IOException {
                    revalidate();
                    super.sendError(sc);
                }

                @Override
                public void sendError(int sc, String msg) throws IOException {
                    revalidate();
                    super.sendError(sc, msg);
                }

                private void revalidate() {
                    if (containsHeader(HttpHeaders.CACHE_CONTROL)) {
                        setHeader(HttpHeaders.CACHE_CONTROL, "no-cache");
                    }
                }
            });
        }

    }

}
