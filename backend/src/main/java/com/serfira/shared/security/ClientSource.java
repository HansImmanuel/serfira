package com.serfira.shared.security;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The client source key that the login lockout and the auth rate limit count against (task T47; ADR-022 D12
 * and ADR-023 D8 addenda).
 *
 * <p>It is derived from {@code HttpServletRequest.getRemoteAddr()}: the socket peer, or a trusted proxy's
 * forwarded address only when a deployment configures one ({@code server.forward-headers-strategy}, pinned to
 * {@code none} by default). An IPv4 address is its own source. An IPv6 address is keyed by its <b>/64</b>,
 * because one host or subscriber normally owns a whole /64; keying by full address would hand that host an
 * unlimited supply of sources. An IPv4-mapped IPv6 address is the IPv4 source.
 *
 * <p>Only a strict address literal is parsed, so this never performs a DNS lookup: a full dotted quad is read
 * octet by octet, and only a value containing {@code :} reaches {@link InetAddress#getByName}, which parses such
 * a value as an IPv6 literal and never resolves it. Anything else, including a hex-only hostname such as
 * {@code cafe} and BSD shorthand such as {@code 12}, is used verbatim, cut to {@link #MAX_LENGTH} (the
 * {@code login_failure.source_key} column width).
 */
public final class ClientSource {

	/** Longest key produced; equals the {@code login_failure.source_key} column width (V27). */
	public static final int MAX_LENGTH = 64;

	static final String UNKNOWN = "unknown";

	private static final Pattern IPV4_LITERAL = Pattern.compile("(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})");

	private static final Pattern IPV6_LITERAL = Pattern.compile("(?=.*:)[0-9A-Fa-f:][0-9A-Fa-f:.]*");

	private ClientSource() {
	}

	/** The source key for a remote address. */
	public static String of(String remoteAddress) {
		if (remoteAddress == null || remoteAddress.isBlank()) {
			return UNKNOWN;
		}
		String address = remoteAddress.strip();
		int zone = address.indexOf('%');
		String literal = zone >= 0 ? address.substring(0, zone) : address;
		Matcher ipv4 = IPV4_LITERAL.matcher(literal);
		if (ipv4.matches()) {
			String dottedQuad = dottedQuad(ipv4);
			if (dottedQuad != null) {
				return dottedQuad;
			}
		} else if (IPV6_LITERAL.matcher(literal).matches()) {
			try {
				// Contains ':', so InetAddress parses it as an IPv6 literal (or rejects it) without name resolution.
				InetAddress parsed = InetAddress.getByName(literal);
				if (parsed instanceof Inet4Address) {
					return parsed.getHostAddress();
				}
				if (parsed instanceof Inet6Address) {
					return slash64(parsed.getAddress());
				}
			} catch (UnknownHostException | IllegalArgumentException ex) {
				// Not a valid literal after all; fall through to the verbatim key.
			}
		}
		return address.length() <= MAX_LENGTH ? address : address.substring(0, MAX_LENGTH);
	}

	/** The canonical dotted quad, or {@code null} when an octet is above 255. */
	private static String dottedQuad(Matcher ipv4) {
		StringBuilder canonical = new StringBuilder();
		for (int group = 1; group <= 4; group++) {
			int octet = Integer.parseInt(ipv4.group(group));
			if (octet > 255) {
				return null;
			}
			canonical.append(group == 1 ? "" : ".").append(octet);
		}
		return canonical.toString();
	}

	private static String slash64(byte[] bytes) {
		StringBuilder prefix = new StringBuilder();
		for (int group = 0; group < 4; group++) {
			int value = ((bytes[2 * group] & 0xff) << 8) | (bytes[2 * group + 1] & 0xff);
			prefix.append(Integer.toHexString(value)).append(':');
		}
		return prefix.append(":/64").toString();
	}
}
