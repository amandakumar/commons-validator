/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.commons.validator.routines;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Test cases for InetAddressValidator.
 */
class InetAddressValidatorTest {

    private InetAddressValidator validator;

    @BeforeEach
    protected void setUp() {
        validator = new InetAddressValidator();
    }

    /**
     * Test obviously broken IPs.
     */
    @Test
    void testBrokenInetAddresses() {
        assertFalse(validator.isValid("124.14.32.abc"), "IP with characters should be invalid");
        // TODO: there is some debate as to whether leading zeros should be allowed
        // They are ambiguous: does the leading 0 mean octal?
        assertFalse(validator.isValid("124.14.32.01"), "IP with leading zeroes should be invalid");
        assertFalse(validator.isValid("23.64.12"), "IP with three groups should be invalid");
        assertFalse(validator.isValid("26.34.23.77.234"), "IP with five groups should be invalid");
        // empty string
        assertFalse(validator.isValidInet6Address(""), "IP empty string should be invalid");
    }

    /**
     * Test valid and invalid IPs from each address class.
     */
    @Test
    void testInetAddressesByClass() {
        assertTrue(validator.isValid("24.25.231.12"), "class A IP should be valid");
        assertFalse(validator.isValid("2.41.32.324"), "illegal class A IP should be invalid");
        assertTrue(validator.isValid("135.14.44.12"), "class B IP should be valid");
        assertFalse(validator.isValid("154.123.441.123"), "illegal class B IP should be invalid");
        assertTrue(validator.isValid("213.25.224.32"), "class C IP should be valid");
        assertFalse(validator.isValid("201.543.23.11"), "illegal class C IP should be invalid");
        assertTrue(validator.isValid("229.35.159.6"), "class D IP should be valid");
        assertFalse(validator.isValid("231.54.11.987"), "illegal class D IP should be invalid");
        assertTrue(validator.isValid("248.85.24.92"), "class E IP should be valid");
        assertFalse(validator.isValid("250.21.323.48"), "illegal class E IP should be invalid");
    }

    /**
     * Test IPs that point to real, well-known hosts (without actually looking them up).
     */
    @Test
    void testInetAddressesFromTheWild() {
        assertTrue(validator.isValid("140.211.11.130"), "www.apache.org IP should be valid");
        assertTrue(validator.isValid("72.14.253.103"), "www.l.google.com IP should be valid");
        assertTrue(validator.isValid("199.232.41.5"), "fsf.org IP should be valid");
        assertTrue(validator.isValid("216.35.123.87"), "appscs.ign.com IP should be valid");
    }

    /**
     * Test IPv6 addresses.
     * <p>
     * These tests were ported from a <a href="https://download.dartware.com/thirdparty/test-ipv6-regex.pl">Perl script</a>.
     * </p>
     */
    @Test
    void testIPv6() {
        // The original Perl script contained a lot of duplicate tests.
        // I removed the duplicates I noticed, but there may be more.
        // full
        // IPv4 addresses as dotted-quads
        assertTrue(validator.isValidInet6Address("1:2:3:4:5:6:1.2.3.4"), "IPV6 1:2:3:4:5:6:1.2.3.4 should be valid");
        // instead of "."
        // in IPv4
        // deprecated
        // address, full
        // Testing IPv4 addresses represented as dotted-quads
        // Leading zeroes in IPv4 addresses not allowed: some systems treat the leading "0" in ".086" as the start of an octal number
        // Trying combinations of "0" and "::"
        // These are all syntactically correct, but are bad form
    }

    /**
     * Test reserved IPs.
     */
    @Test
    void testReservedInetAddresses() {
        assertTrue(validator.isValid("127.0.0.1"), "localhost IP should be valid");
        assertTrue(validator.isValid("255.255.255.255"), "broadcast IP should be valid");
    }

    @Test
    void testValidator335() {
        assertTrue(validator.isValid("2001:0438:FFFE:0000:0000:0000:0000:0A35"), "2001:0438:FFFE:0000:0000:0000:0000:0A35 should be valid");
    }

    @Test
    void testValidator419() {
        String addr;
        addr = "0:0:0:0:0:0:13.1.68.3";
        assertTrue(validator.isValid(addr));
        addr = "0:0:0:0:0:FFFF:129.144.52.38";
        assertTrue(validator.isValid(addr), addr);
        addr = "::13.1.68.3";
        assertTrue(validator.isValid(addr), addr);
        addr = "::FFFF:129.144.52.38";
        assertTrue(validator.isValid(addr), addr);
        addr = "::ffff:192.168.1.1:192.168.1.1";
        assertFalse(validator.isValid(addr), addr);
        addr = "::192.168.1.1:192.168.1.1";
        assertFalse(validator.isValid(addr), addr);
    }

    /**
     * Inet6Address may also contain a scope id.
     */
    @Test
    void testValidator445() {
        final String[] valid = { "2001:0000:1234:0000:0000:C1C0:ABCD:0876", "2001:0000:1234:0000:0000:C1C0:ABCD:0876/123", "2001:0000:1234:0000:0000:C1C0:ABCD:0876/0", "2001:0000:1234:0000:0000:C1C0:ABCD:0876%0", "2001:0000:1234:0000:0000:C1C0:ABCD:0876%abcdefgh" };
        final String[] invalid = { // too big
        "2001:0000:1234:0000:0000:C1C0:ABCD:0876/129", // sign not allowed
        "2001:0000:1234:0000:0000:C1C0:ABCD:0876/-0", // sign not allowed
        "2001:0000:1234:0000:0000:C1C0:ABCD:0876/+0", // non-digit
        "2001:0000:1234:0000:0000:C1C0:ABCD:0876/10O", // /bits before %node-id
        "2001:0000:1234:0000:0000:C1C0:ABCD:0876/0%0", // space in node id
        "2001:0000:1234:0000:0000:C1C0:ABCD:0876%abc defgh", // '%' in node id
        "2001:0000:1234:0000:0000:C1C0:ABCD:0876%abc%defgh" };
        for (final String item : valid) {
            assertTrue(validator.isValid(item), item + " should be valid");
        }
        for (final String item : invalid) {
            assertFalse(validator.isValid(item), item + " should be invalid");
        }
    }
}
