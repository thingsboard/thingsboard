// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.dao.service;

import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.thingsboard.server.exception.DataValidationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.spy;

@Slf4j
public class DataValidatorTest {

    DataValidator<?> dataValidator;

    @BeforeEach
    void setUp() {
        dataValidator = spy(DataValidator.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "coffee", "1", "big box", "世界", "!", "--", "~!@#$%^&*()_+=-/|\\[]{};:'`\"?<>,.", "\uD83D\uDC0C", "\041",
            "Gdy Pomorze nie pomoże, to pomoże może morze, a gdy morze nie pomoże, to pomoże może Gdańsk",
    })
    void validateName_thenOK(final String name) {
        dataValidator.validateString("Device name", name);
        dataValidator.validateString("Asset name", name);
        dataValidator.validateString("Asset profile name", name);
        dataValidator.validateString("Alarm type", name);
        dataValidator.validateString("Customer name", name);
        dataValidator.validateString("Tenant name", name);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", " ", "  ", "\n", "\r\n", "\t", "\000", "\000\000", "\001", "\002", "\040", "\u0000", "\u0000\u0000",
            "F0929906\000\000\000\000\000\000\000\000\000", "\000\000\000F0929906",
            "\u0000F0929906", "F092\u00009906", "F0929906\u0000"
    })
    void validateName_thenDataValidationException(final String name) {
        DataValidationException exception;
        exception = Assertions.assertThrows(DataValidationException.class, () -> dataValidator.validateString("Asset name", name));
        log.warn("Exception message Asset name: {}", exception.getMessage());
        assertThat(exception.getMessage()).as("message Asset name").containsPattern("Asset name .*");

        exception = Assertions.assertThrows(DataValidationException.class, () -> dataValidator.validateString("Device name", name));
        log.warn("Exception message Device name: {}", exception.getMessage());
        assertThat(exception.getMessage()).as("message Device name").containsPattern("Device name .*");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "aZ1_!#$%&'*+/=?`{|}~^.-@mail.io", "support@thingsboard.io",
    })
    public void validateEmail(String email) {
        DataValidator.validateEmail(email);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "test:1@mail.io", "test()1@mail.io", "test[]1@mail.io",
            "test\\1@mail.io", "test\"1@mail.io", "test<>1@mail.io",
    })
    public void validateEmailInvalid(String email) {
        Assertions.assertThrows(DataValidationException.class, () -> DataValidator.validateEmail(email));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "example.com", "iot.example.test", "iot.example.test:8080", "iot.example.test:65535",
            "example.com:0", "example.com:1", "example.com:80", "example.com:443", "example.com:8080",
            "example.com:9999", "example.com:10000", "example.com:65534", "example.com:65535",
            "example.com:08080", "example.com:00000", "example.com:00001",
            // The existing hostname regex accepts a leading hyphen through its dotted-suffix alternative.
            "-example.com:8080"
    })
    void isValidDomainAcceptsHostnamesWithOptionalPorts(String domainName) {
        assertThat(DataValidator.isValidDomain(domainName)).isTrue();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            "-iot.example.test:8080", "iot.example.test:", "iot.example.test:http", "iot.example.test:-1",
            "iot.example.test:123456", "https://iot.example.test:8080", "iot.example.test:8080/login",
            "example.com:65536", "example.com:65537", "example.com:99999", "example.com:100000",
            "example.com:2147483647", "example.com:2147483648", "example.com:-1", "example.com:+80",
            "example.com:", "example.com:http", "example.com:8080:80", "example.com::8080",
            "example.com:8080/login", "example.com:8080?query=value", "example.com:8080#fragment",
            "https://example.com:8080", "EXAMPLE.COM:8080",
            "example.com: 80", "example.com:80 ", "example.com:8\t0", "example.com:\u0668\u0660",
            "example.com:\uFF18\uFF10", "example.com:8\n0", "example.com:80\n", "example.com:80\r\n",
            " ", "\t", "\n"
    })
    void isValidDomainRejectsInvalidHostnamesAndPorts(String domainName) {
        assertThat(DataValidator.isValidDomain(domainName)).as("domain name %s", domainName).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "localhost", "localhost:0", "localhost:1", "localhost:8080",
            "localhost:65535", "localhost:65536", "localhost:99999", "localhost:08080"
    })
    void isValidDomainAcceptsLegacyLocalhostPorts(String domainName) {
        assertThat(DataValidator.isValidDomain(domainName)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "localhost:100000", "localhost:-1", "localhost:+80", "localhost:",
            "localhost:http", "localhost:8080:80", "localhost:8080/login"
    })
    void isValidDomainRejectsMalformedLocalhostPorts(String domainName) {
        assertThat(DataValidator.isValidDomain(domainName)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "azAZ09_.-", "topic",
    })
    public void validateQueueNameOrTopic(String value) {
        DataValidator.validateQueueNameOrTopic(value, "name");
        DataValidator.validateQueueNameOrTopic(value, "topic");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", " ", "  ", "\n", "\r\n", "\t", "\000", "\000\000", "\001", "\002", "\040", "\u0000", "\u0000\u0000",
            "topic@home", "!", ",", "Łódź",
            "\uD83D\uDC0C", "\041",
            "F0929906\000\000\000\000\000\000\000\000\000",
    })
    public void validateQueueNameOrTopicInvalid(String value) {
        Assertions.assertThrows(DataValidationException.class, () -> DataValidator.validateQueueNameOrTopic(value, "name"));
        Assertions.assertThrows(DataValidationException.class, () -> DataValidator.validateQueueNameOrTopic(value, "topic"));
    }

}
