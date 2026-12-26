package org.tbk.tor.spring.filter;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.tbk.tor.hs.HiddenServiceDefinition;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URL;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

class OnionLocationHeaderFilterTest {
    private static final String HEADER_NAME = "Onion-Location";

    private MockHttpServletRequest request;
    private MockHttpServletResponse response;
    private MockFilterChain filterChain;

    private File hostnameFile;

    @BeforeEach
    @SuppressFBWarnings("PATH_TRAVERSAL_IN")
    void setUp() {
        this.request = new MockHttpServletRequest("GET", "/");
        this.request.setSecure(true);

        this.response = new MockHttpServletResponse();
        this.filterChain = new MockFilterChain();

        URL hostnameUrl = getClass().getClassLoader().getResource("org/tbk/tor/spring/filter/hostname");
        assertThat("sanity check", hostnameUrl, is(notNullValue()));

        this.hostnameFile = new File(hostnameUrl.getFile());

        assertThat("sanity check - hostname file must exist", this.hostnameFile.exists(), is(true));
        assertThat("sanity check - hostname file is readable", this.hostnameFile.canRead(), is(true));
    }

    private HiddenServiceDefinition hiddenService(int virtualPort) {
        return hiddenService(hostnameFile.getParentFile(), virtualPort);
    }

    private static HiddenServiceDefinition hiddenService(File directory, int virtualPort) {
        return HiddenServiceDefinition.builder()
                .directory(directory)
                .virtualPort(virtualPort)
                .port(8080)
                .host(InetAddress.getLoopbackAddress().getHostAddress())
                .build();
    }

    private void prepareHttpsRequest(String serverName) {
        request.setScheme("https");
        request.setServerName(serverName);
        request.setServerPort(443);
        request.setSecure(true);
    }

    private void prepareHttpRequest(String serverName) {
        request.setScheme("http");
        request.setServerName(serverName);
        request.setServerPort(80);
        request.setSecure(false);
    }

    @Test
    void noop() throws ServletException, IOException {
        OnionLocationHeaderFilter sut = OnionLocationHeaderFilter.noop();
        sut.setAllowOnLocalhostWithHttp(true);

        sut.doFilter(request, response, filterChain);

        assertThat(response.getHeaderNames(), not(hasItem(HEADER_NAME)));
        assertThat("filter chain is continued", filterChain.getRequest(), is(request));
    }

    @Test
    void create() throws ServletException, IOException {
        OnionLocationHeaderFilter sut = OnionLocationHeaderFilter.create(hiddenService(80));
        sut.setAllowOnLocalhostWithHttp(true);

        sut.doFilter(request, response, filterChain);

        assertThat(response.getHeaderNames(), hasItem(HEADER_NAME));
        assertThat(response.getHeaderValue(HEADER_NAME), is("http://test.onion/"));
        assertThat("filter chain is continued", filterChain.getRequest(), is(request));
    }

    @ParameterizedTest(name = "virtualPort={0} -> {1}")
    @CsvSource({
            "80, http://test.onion/",
            "443, http://test.onion:443/",
            "8080, http://test.onion:8080/",
    })
    void itShouldAddPortOnlyIfNotDefaultForHttpOnHttpsRequest(int virtualPort, String expectedHeaderValue)
            throws ServletException, IOException {
        prepareHttpsRequest("www.example.com");

        OnionLocationHeaderFilter sut = OnionLocationHeaderFilter.create(hiddenService(virtualPort));
        sut.doFilter(request, response, filterChain);

        assertThat(response.getHeaderValue(HEADER_NAME), is(expectedHeaderValue));
    }

    @ParameterizedTest(name = "virtualPort={0} -> {1}")
    @CsvSource({
            "80, http://test.onion/",
            "443, http://test.onion:443/",
    })
    void itShouldAddPortOnlyIfNotDefaultForHttpOnLocalhostHttpRequest(int virtualPort, String expectedHeaderValue)
            throws ServletException, IOException {
        prepareHttpRequest("localhost");

        OnionLocationHeaderFilter sut = OnionLocationHeaderFilter.create(hiddenService(virtualPort));
        sut.setAllowOnLocalhostWithHttp(true);
        sut.doFilter(request, response, filterChain);

        assertThat(response.getHeaderValue(HEADER_NAME), is(expectedHeaderValue));
    }

    @Test
    void itShouldPreserveRequestPath() throws ServletException, IOException {
        prepareHttpsRequest("www.example.com");
        request.setRequestURI("/foo/bar");

        OnionLocationHeaderFilter sut = OnionLocationHeaderFilter.create(hiddenService(80));
        sut.doFilter(request, response, filterChain);

        assertThat(response.getHeaderValue(HEADER_NAME), is("http://test.onion/foo/bar"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"localhost", "127.0.0.1"})
    void itShouldAddHeaderOnLocalhostHttpIfAllowed(String serverName) throws ServletException, IOException {
        prepareHttpRequest(serverName);

        OnionLocationHeaderFilter sut = OnionLocationHeaderFilter.create(hiddenService(80));
        sut.setAllowOnLocalhostWithHttp(true);
        sut.doFilter(request, response, filterChain);

        assertThat(response.getHeaderNames(), hasItem(HEADER_NAME));
    }

    @Test
    void itShouldNotAddHeaderOnLocalhostHttpIfNotAllowed() throws ServletException, IOException {
        prepareHttpRequest("localhost");

        OnionLocationHeaderFilter sut = OnionLocationHeaderFilter.create(hiddenService(80));
        sut.setAllowOnLocalhostWithHttp(false);
        sut.doFilter(request, response, filterChain);

        assertThat(response.getHeaderNames(), not(hasItem(HEADER_NAME)));
    }

    @Test
    void itShouldNotAddHeaderOnNonLocalhostHttpEvenIfLocalhostIsAllowed() throws ServletException, IOException {
        prepareHttpRequest("www.example.com");

        OnionLocationHeaderFilter sut = OnionLocationHeaderFilter.create(hiddenService(80));
        sut.setAllowOnLocalhostWithHttp(true);
        sut.doFilter(request, response, filterChain);

        assertThat(response.getHeaderNames(), not(hasItem(HEADER_NAME)));
    }

    @Test
    void itShouldNotAddHeaderIfServerNameIsUnknown() throws ServletException, IOException {
        // it might be served by the onion site already: play it safe
        prepareHttpsRequest(null);

        OnionLocationHeaderFilter sut = OnionLocationHeaderFilter.create(hiddenService(80));
        sut.doFilter(request, response, filterChain);

        assertThat(response.getHeaderNames(), not(hasItem(HEADER_NAME)));
    }

    @Test
    void itShouldNotAddHeaderWhenServedByOnionSite() throws ServletException, IOException {
        prepareHttpsRequest("test.onion");

        OnionLocationHeaderFilter sut = OnionLocationHeaderFilter.create(hiddenService(80));
        sut.doFilter(request, response, filterChain);

        assertThat(response.getHeaderNames(), not(hasItem(HEADER_NAME)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "PUT", "PATCH", "DELETE"})
    void itShouldNotAddHeaderOnUnsupportedMethods(String method) throws ServletException, IOException {
        prepareHttpsRequest("www.example.com");
        request.setMethod(method);

        OnionLocationHeaderFilter sut = OnionLocationHeaderFilter.create(hiddenService(80));
        sut.doFilter(request, response, filterChain);

        assertThat(response.getHeaderNames(), not(hasItem(HEADER_NAME)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "HEAD", "OPTIONS"})
    void itShouldAddHeaderOnSupportedMethods(String method) throws ServletException, IOException {
        prepareHttpsRequest("www.example.com");
        request.setMethod(method);

        OnionLocationHeaderFilter sut = OnionLocationHeaderFilter.create(hiddenService(80));
        sut.doFilter(request, response, filterChain);

        assertThat(response.getHeaderNames(), hasItem(HEADER_NAME));
    }

    @Test
    void itShouldNotOverrideExistingHeader() throws ServletException, IOException {
        prepareHttpsRequest("www.example.com");
        response.addHeader(HEADER_NAME, "http://existing.onion/");

        OnionLocationHeaderFilter sut = OnionLocationHeaderFilter.create(hiddenService(80));
        sut.doFilter(request, response, filterChain);

        assertThat(response.getHeaders(HEADER_NAME), contains("http://existing.onion/"));
    }

    @Test
    void itShouldNotAddHeaderIfVirtualHostIsUnavailable() throws ServletException, IOException {
        prepareHttpsRequest("www.example.com");
        File directoryWithoutHostnameFile = new File("build/tmp/onion-location-header-filter-test-missing-hostname");

        OnionLocationHeaderFilter sut = OnionLocationHeaderFilter.create(hiddenService(directoryWithoutHostnameFile, 80));
        sut.doFilter(request, response, filterChain);

        assertThat(response.getHeaderNames(), not(hasItem(HEADER_NAME)));
        assertThat("filter chain is continued", filterChain.getRequest(), is(request));
    }
}
