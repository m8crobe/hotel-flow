package com.hotelflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ProdSecurityUnitTests {
    @Test
    void trustedProxyValidatorAllowsPrivateAndFailClosedRegexAndRejectsPublicWildcards() {
        assertThatCode(() -> TrustedProxyValidator.validate("(?! )")).doesNotThrowAnyException();
        assertThatCode(() -> TrustedProxyValidator.validate("(?!)")).doesNotThrowAnyException();
        assertThatCode(() -> TrustedProxyValidator.validate("\\Q172.30.67.2\\E"))
                .doesNotThrowAnyException();
        assertThatCode(
                        () ->
                                TrustedProxyValidator.validate(
                                        "^10\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}$"))
                .doesNotThrowAnyException();
        assertThatCode(() -> TrustedProxyValidator.validate("^127\\.0\\.0\\.1$"))
                .doesNotThrowAnyException();

        assertThatThrownBy(() -> TrustedProxyValidator.validate(".*"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> TrustedProxyValidator.validate(".+"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> TrustedProxyValidator.validate("^(?:8\\.8\\.8\\.8|10\\.0\\.0\\.1)$"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> TrustedProxyValidator.validate("[unclosed"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void adminIpAllowlistMatchesExactAndCidrAndRejectsMalformedEntries() {
        var unrestricted = new AdminIpAllowlist("");
        assertThat(unrestricted.isRestricted()).isFalse();
        assertThat(unrestricted.allows("203.0.113.5")).isTrue();

        var allowlist = new AdminIpAllowlist("203.0.113.10, 198.51.100.0/24, 2001:db8::/32");
        assertThat(allowlist.isRestricted()).isTrue();
        assertThat(allowlist.allows("203.0.113.10")).isTrue();
        assertThat(allowlist.allows("::ffff:203.0.113.10")).isTrue();
        assertThat(allowlist.allows("::ffff:203.0.113.11")).isFalse();
        assertThat(allowlist.allows("203.0.113.11")).isFalse();
        assertThat(allowlist.allows("198.51.100.42")).isTrue();
        assertThat(allowlist.allows("198.51.101.1")).isFalse();
        assertThat(allowlist.allows("2001:db8::1")).isTrue();
        assertThat(allowlist.allows("2001:db9::1")).isFalse();
        assertThat(allowlist.allows("dead:beef")).isFalse();
        assertThat(allowlist.allows("not-an-ip")).isFalse();
        assertThat(allowlist.allows("999.0.0.1")).isFalse();

        assertThatThrownBy(() -> new AdminIpAllowlist("example.com"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AdminIpAllowlist("dead:beef"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AdminIpAllowlist("203.0.113.10/33"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AdminIpAllowlist("203.0.113.10/abc"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
