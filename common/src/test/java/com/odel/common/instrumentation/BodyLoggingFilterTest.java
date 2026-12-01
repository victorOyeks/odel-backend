package com.odel.common.instrumentation;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class BodyLoggingFilterTest {
    @Test
    void bankAccountNumbersAreMasked() {
        String masked = BodyLoggingFilter.mask("{\"bankCode\":\"058\",\"accountNumber\":\"0123454521\",\"account_number\":1234567890,\"accountName\":\"WESLEY ODEL\"}");
        assertThat(masked).doesNotContain("0123454521").doesNotContain("1234567890").contains("\"accountName\":\"WESLEY ODEL\"");
    }

    @Test
    void passwordsStayMasked() {
        assertThat(BodyLoggingFilter.mask("{\"password\":\"Adeola2026\"}")).isEqualTo("{\"password\":\"***\"}");
    }

    @Test
    void secretHeadersAreMaskedAndOthersShown() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/payments");
        request.addHeader("Host", "wesley.odel-dev.oyeksglobal.com");
        request.addHeader("Authorization", "Bearer abc.def");
        request.addHeader("Cookie", "ODEL_SESSION=secret");
        request.addHeader("X-Internal-Key", "dev-internal-key");

        String headers = BodyLoggingFilter.headers(request);

        assertThat(headers).contains("Host=wesley.odel-dev.oyeksglobal.com");
        assertThat(headers).contains("Authorization=***").contains("Cookie=***").contains("X-Internal-Key=***");
        assertThat(headers).doesNotContain("abc.def").doesNotContain("ODEL_SESSION=secret").doesNotContain("dev-internal-key");
    }

    @Test
    void jsonBodiesArePrintedIndentedAndMasked() {
        String pretty = BodyLoggingFilter.pretty("{\"email\":\"adeola@wesleyuni.edu.ng\",\"password\":\"Odel123!\"}");

        assertThat(pretty).startsWith("\n{");
        assertThat(pretty).contains("\"email\" : \"adeola@wesleyuni.edu.ng\"");
        assertThat(pretty).contains("\"password\" : \"***\"");
        assertThat(pretty).doesNotContain("Odel123!");
    }

    @Test
    void textThatIsNotJsonIsPrintedAsItIsAndAnEmptyBodyAsNothing() {
        assertThat(BodyLoggingFilter.pretty("name=Adeola")).isEqualTo("\nname=Adeola");
        assertThat(BodyLoggingFilter.pretty("")).isEmpty();
    }
}
