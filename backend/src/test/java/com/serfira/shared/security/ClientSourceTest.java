package com.serfira.shared.security;

import java.time.Duration;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * The client source key shared by the login lockout and the auth rate limit (task T47 review): an IPv4 address
 * as is, an IPv6 address by its /64 (one host or subscriber normally owns a whole /64), never a DNS lookup.
 */
class ClientSourceTest {

	@Test
	void anIpv4AddressIsItsOwnSource() {
		assertThat(ClientSource.of("203.0.113.7")).isEqualTo("203.0.113.7");
	}

	@Test
	void ipv6AddressesInOneSlash64ShareOneSource() {
		assertThat(ClientSource.of("2001:db8:a:1::1")).isEqualTo(ClientSource.of("2001:0db8:000a:0001:ffff::9"))
				.isEqualTo("2001:db8:a:1::/64");
	}

	@Test
	void ipv6AddressesInDifferentSlash64sAreDifferentSources() {
		assertThat(ClientSource.of("2001:db8:a:1::1")).isNotEqualTo(ClientSource.of("2001:db8:a:2::1"));
	}

	@Test
	void anIpv4MappedIpv6AddressIsTheIpv4Source() {
		assertThat(ClientSource.of("::ffff:203.0.113.7")).isEqualTo("203.0.113.7");
	}

	@Test
	void aZoneIdIsIgnored() {
		assertThat(ClientSource.of("fe80::1%eth0")).isEqualTo("fe80:0:0:0::/64");
	}

	@Test
	void aHexOnlyHostnameIsKeptVerbatimWithoutADnsLookup() {
		// "cafe" looks like hex; handing it to InetAddress.getByName would resolve it through DNS (seconds).
		String key = assertTimeoutPreemptively(Duration.ofMillis(500), () -> ClientSource.of("cafe"));

		assertThat(key).isEqualTo("cafe");
	}

	@Test
	void onlyAFullDottedQuadIsReadAsIpv4() {
		// InetAddress also accepts BSD shorthand ("12" is 0.0.0.12); a forwarded value is not an address literal.
		assertThat(ClientSource.of("12")).isEqualTo("12");
		assertThat(ClientSource.of("1.2.3")).isEqualTo("1.2.3");
		assertThat(ClientSource.of("1.2.3.999")).isEqualTo("1.2.3.999");
	}

	@Test
	void aMissingOrUnparseableAddressIsKeptBoundedAndNeverResolved() {
		assertThat(ClientSource.of(null)).isEqualTo("unknown");
		assertThat(ClientSource.of("  ")).isEqualTo("unknown");
		// A hostname is never looked up; it is used verbatim, cut to the column width.
		assertThat(ClientSource.of("not-an-address.example")).isEqualTo("not-an-address.example");
		assertThat(ClientSource.of("x".repeat(100))).hasSize(ClientSource.MAX_LENGTH);
	}
}
