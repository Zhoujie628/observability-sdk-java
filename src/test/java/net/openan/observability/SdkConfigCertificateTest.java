/*
 * Copyright (c) 2026 Huawei Technologies Co., Ltd.
 * All Rights Reserved.
 *
 * SPDX-License-Identifier: Apache-2.0
 *
 *    Licensed under the Apache License, Version 2.0 (the License); you may
 *    not use this file except in compliance with the License. You may obtain
 *    a copy of the License at
 *
 *         http://www.apache.org/licenses/LICENSE-2.0
 *
 *    Unless required by applicable law or agreed to in writing, software
 *    distributed under the License is distributed on an AS IS BASIS, WITHOUT
 *    WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the
 *    License for the specific language governing permissions and limitations
 *    under the License.
 */
package net.openan.observability;

import org.junit.jupiter.api.*;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * SdkConfig certificate file reading: trusted/client certificate and private
 * key parsing, missing file handling, and mTLS configuration validation.
 *
 * <p>Uses a throwaway self-signed test certificate (10-year validity) to
 * exercise the certificate-reading success paths cross-platform without
 * requiring keytool or openssl at test runtime.
 */
class SdkConfigCertificateTest {

    private static final String CERT_PEM = """
            -----BEGIN CERTIFICATE-----
            MIIC+jCCAeKgAwIBAgIJAI6kNy1rnDxoMA0GCSqGSIb3DQEBDAUAMCsxCzAJBgNV
            BAYTAlVTMQ0wCwYDVQQKEwR0ZXN0MQ0wCwYDVQQDEwR0ZXN0MB4XDTI2MTIwNzA3
            NDgyNVoXDTM2MTIwNDA3NDgyNVowKzELMAkGA1UEBhMCVVMxDTALBgNVBAoTBHRl
            c3QxDTALBgNVBAMTBHRlc3QwggEiMA0GCSqGSIb3DQEBAQUAA4IBDwAwggEKAoIB
            AQDSAPpw8NI7a5HuRTEQwXB6utE31VZrChq7FPHiVt936TM4ExbX34lhEo3PNJ4A
            E+i0bftCzBHcjjLc/uiwiBJMHX2x35JjXqowVcZMroBSoLjUeVYu69k9/FFnZVNQ
            ke6RPjSpJ48aGsqNy+M09TfqO9mGvR/tFFGy7m7rqooNJpVVmSvsJ9qSEdxX5Zc1
            rq84CVJasyVDiIr5v/4xJfRv0aT5xhAsE4Gls5xZriLYDAmY8VCUm5UfsZuJhRX5
            J31bESrL026RyNno/MBZN18D9/s0BCm8txbY+x4wtdDlXVZGX//WOrciRuAKwRG2
            m8ApzQhkEG8R/CcDWdzBtb0DAgMBAAGjITAfMB0GA1UdDgQWBBSUPg2TKTuPjl3/
            7GzSkSzcaC4ZSzANBgkqhkiG9w0BAQwFAAOCAQEAk7qZrKZp0Yn/NnQJZZIzLi7w
            hIC5o02QQ0CJbcvLA00E4X79kiS7zdEFo1K6Ky9EPHgFVXYHWuZ/kgly/gly57Xt
            AThwpH79uGU2bivY/b0n6FbrwdwRYFTz3Yldvw3Fewku15Z2MsUL8vfnvu+gzGSb
            dxCetzOgE6acvUerNvof90zlf7zR+EdZEH6pA+cuqrGCzqGmkeypSDh/FXeCzLY4
            VTYZwzoo9LD9KhpAITAwDm0eFsRnS+ByidZyRvkCkmvRl8zNQOy4tZ0g2/ZxZN5u
            5XLXzy1kXzqbpAk2vpNj+yPj/9Opkt/kT5Dbik1gJPI3Zm71EvT/3uVAh1JvmA==
            -----END CERTIFICATE-----
            """;

    private static final String KEY_PEM = """
            -----BEGIN PRIVATE KEY-----
            MIIEvgIBADANBgkqhkiG9w0BAQEFAASCBKgwggSkAgEAAoIBAQDSAPpw8NI7a5Hu
            RTEQwXB6utE31VZrChq7FPHiVt936TM4ExbX34lhEo3PNJ4AE+i0bftCzBHcjjLc
            /uiwiBJMHX2x35JjXqowVcZMroBSoLjUeVYu69k9/FFnZVNQke6RPjSpJ48aGsqN
            y+M09TfqO9mGvR/tFFGy7m7rqooNJpVVmSvsJ9qSEdxX5Zc1rq84CVJasyVDiIr5
            v/4xJfRv0aT5xhAsE4Gls5xZriLYDAmY8VCUm5UfsZuJhRX5J31bESrL026RyNno
            /MBZN18D9/s0BCm8txbY+x4wtdDlXVZGX//WOrciRuAKwRG2m8ApzQhkEG8R/CcD
            WdzBtb0DAgMBAAECggEAUgMjyxuhXqdB1GWdJcgFn0h6EG32U9McYVdqp1P57aBa
            6lk6IJAh3JEcZIFN+wXLaTtSVuHPT+0QnBHI2bgqPSN/RQnk532+xSWaTbQQVTSD
            Oicwqx5cNsLlH5YIlXyISJycgDr8vdsco4euca4aahV5fA87+qBmz5QiKVLumvdy
            lYAcugEXf0RBcoeBdK+o9R0E9cqIYaFAeMnUFL4SI4dEbmHhPR4LUA+WyTpLfsgR
            ktBSdPKWMdnh7vp9Brvefnj8r3CK4Ld15thaLd9cK2X/GODaertPVq6VrYk40oEH
            JAO8et+xPsmyMilqdI+smyrB5QLQvf2V75m5Pmml4QKBgQD+Xf1GPI2+VLLXVRjY
            UebRHU3SlaezouV+vBcttgT/3J2xzn2XehjHH25vI7p4h0ntgolst72cXsVCKDx/
            pRUiSJxyPqinusPGAjlhkjdNm+FwZlz8vp7w7wgHzbnPfCGWIEoyYE8fLQ/vWgXV
            a++AUsZmSzR8ydevLUlTetK2OQKBgQDTWhXIk/UTnTdSuKcjEkKuEMAUVh+v1ydB
            /ji4K2iVVjHPTd46+IXqvBgEfjfLRb1x8FaDaE8v0ndxoxhBfw2Ft/rcWwXnp69z
            lK5vYQVeasRbpL5yl8/9kIJlvnoSTDpk0SLw0qPqZHOGSW5Z8Fmyx0ng2qhRGJFq
            FMM/6xitGwKBgQD6zdvMJCqybzsDfMGJkX/f0mAIck0vnz9fbcAA70cQrQvD5NEK
            yXWi6IfwB6915hdrm1k7HBRWGU+wQpIcXb5v1l6Deuq6rzkXhNvlK9FhsYBgXl3z
            S1TWRSmK4DsErOVE7EOcVj/NgpYCr6Wu4MT+px8+f4qaPD5xWFrDeAhJaQKBgF7x
            7DFEDme2S8EUhLjjniLWEYPRQMDclZ022EIb9gqIQy4OnBO/y2EtCFkUXnoppTZH
            MoYr2M7x7IiXLPFXYzq78K0HEvsDQHVayJXubtwAeJ92vbt66YvOXFXaoLoRlnXt
            4ZVv+wT0BVXBLRqoN5NxpYWmlNCBiemu1BulwFsbAoGBAOLb9UniHvVyu9ZUUFrI
            kSe2uVgd9lbo+o4WX/ADvXWJn3LJyRHqJ5ZaJSQ1xDaBYam4N4Ij8JcTCNDw8JK9
            bp0jRU9d6UCvEXR9QTBZH67Nwpmp7XaCW7ml8wAA3uKF7YkrP9xTIFYzre/wZTHe
            kl5AmEO/Ug5BkjK1XRoINJyH
            -----END PRIVATE KEY-----
            """;

    // === trustedCertificate on http (not https) ===

    /** trustedCertificate 配置在 http endpoint(非 https)上应抛出 IllegalArgumentException */
    @Test
    void configTrustedCertOnHttp() {
        assertThrows(IllegalArgumentException.class, () ->
                SdkConfig.builder()
                        .endpoint("http://127.0.0.1:4318")
                        .protocol("http/protobuf")
                        .trustedCertificate(java.nio.file.Path.of("/tmp/nonexistent-ca.pem"))
                        .build());
    }

    /** clientCertificate 配置在 http endpoint(非 https)上应抛出 IllegalArgumentException */
    @Test
    void configClientCertOnHttp() {
        assertThrows(IllegalArgumentException.class, () ->
                SdkConfig.builder()
                        .endpoint("http://127.0.0.1:4318")
                        .protocol("http/protobuf")
                        .clientCertificate(java.nio.file.Path.of("/tmp/nonexistent-cert.pem"))
                        .build());
    }

    // === trustedCertificate nonexistent file ===

    /** trustedCertificate 指向不存在的文件时应抛出 IllegalArgumentException */
    @Test
    void configTrustedCertNonExistent() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .endpoint("https://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-no-cert-file").enabled(true)
                .trustedCertificate(Path.of("/tmp/nonexistent-cert-" + System.nanoTime() + ".pem"))
                .build());
    }

    /** trustedCertificate 文件内容非 PEM 证书时应抛出 IllegalArgumentException */
    @Test
    void configTrustedCertNoCerts() throws Exception {
        Path certFile = Files.createTempFile("empty-cert", ".pem");
        Files.writeString(certFile, "not a PEM certificate");
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .endpoint("https://127.0.0.1:4317")
                .protocol("grpc")
                .serviceName("test-empty-cert")
                .trustedCertificate(certFile)
                .enabled(true)
                .build());
        Files.deleteIfExists(certFile);
    }

    /** trustedCertificate 文件含非证书 PEM 内容(如注释)应抛出 IllegalArgumentException */
    @Test
    void configTrustedCertNonCertPem() throws Exception {
        Path certFile = Files.createTempFile("non-cert", ".pem");
        Files.writeString(certFile, "# This is not a certificate\n\n");
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .endpoint("https://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-non-cert-pem").enabled(true)
                .trustedCertificate(certFile)
                .build());
        Files.deleteIfExists(certFile);
    }

    /** trustedCertificate 文件含伪造的 PEM 标记但非有效证书应抛出 IllegalArgumentException */
    @Test
    void configTrustedCertValidPem() throws Exception {
        Path certFile = Files.createTempFile("real-cert", ".pem");
        Files.writeString(certFile, "-----BEGIN CERTIFICATE-----\nMIIBdummy\n-----END CERTIFICATE-----\n");
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .endpoint("https://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-dummy-pem").enabled(true)
                .trustedCertificate(certFile)
                .build());
        Files.deleteIfExists(certFile);
    }

    /** trustedCertificate 文件含伪造 PEM 标记在 https 上应抛出 IllegalArgumentException */
    @Test
    void configTrustedCertValidLookingPemHttps() throws Exception {
        Path certFile = Files.createTempFile("trusted-cert", ".pem");
        Files.writeString(certFile, "-----BEGIN CERTIFICATE-----\nMIIBdummy\n-----END CERTIFICATE-----\n");
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .endpoint("https://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-trusted-https").enabled(true)
                .trustedCertificate(certFile)
                .build());
        Files.deleteIfExists(certFile);
    }

    /** 环境变量 OTEL_EXPORTER_OTLP_CERTIFICATE 指向伪造 PEM 文件应抛出 IllegalArgumentException */
    @Test
    void configEnvTrustedCertValidLooking() throws Exception {
        Path certFile = Files.createTempFile("env-cert", ".pem");
        Files.writeString(certFile, "-----BEGIN CERTIFICATE-----\nMIIBdummy\n-----END CERTIFICATE-----\n");
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .enabled(true)
                .build(java.util.Map.of(
                        "OTEL_EXPORTER_OTLP_ENDPOINT", "https://127.0.0.1:4317",
                        "OTEL_EXPORTER_OTLP_PROTOCOL", "grpc",
                        "OTEL_EXPORTER_OTLP_CERTIFICATE", certFile.toString(),
                        "OTEL_SERVICE_NAME", "test-env-trusted-cert")));
        Files.deleteIfExists(certFile);
    }

    // === clientCertificate / clientPrivateKey pairing ===

    /** 仅配置 clientCertificate 而无 clientPrivateKey 应抛出 IllegalArgumentException */
    @Test
    void configClientCertWithoutKey() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .endpoint("https://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-cert-no-key").enabled(true)
                .clientCertificate(Path.of("/tmp/nonexistent-cert.pem"))
                .build());
    }

    /** 仅配置 clientPrivateKey 而无 clientCertificate 应抛出 IllegalArgumentException */
    @Test
    void configClientKeyWithoutCert() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .endpoint("https://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-key-no-cert").enabled(true)
                .clientPrivateKey(Path.of("/tmp/nonexistent-key.pem"))
                .build());
    }

    /** clientCertificate 指向不存在的文件应抛出 IllegalArgumentException */
    @Test
    void configClientCertNonExistent() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .endpoint("https://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-cert-not-found").enabled(true)
                .clientCertificate(Path.of("/tmp/nonexistent-cert-" + System.nanoTime() + ".pem"))
                .clientPrivateKey(Path.of("/tmp/nonexistent-key-" + System.nanoTime() + ".pem"))
                .build());
    }

    // === readClientCertificate / readPrivateKey PEM parsing ===

    /** clientCertificate 文件无 PEM 标记应抛出 IllegalArgumentException */
    @Test
    void configClientCertNoPemMarker() throws Exception {
        Path certFile = Files.createTempFile("no-marker-cert", ".pem");
        Files.writeString(certFile, "just some data\n");
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .endpoint("https://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-no-marker-cert").enabled(true)
                .clientCertificate(certFile)
                .build());
        Files.deleteIfExists(certFile);
    }

    /** clientCertificate 文件含 PEM 标记但无有效证书应抛出 IllegalArgumentException */
    @Test
    void configClientCertPemNoCerts() throws Exception {
        Path certFile = Files.createTempFile("bad-cert", ".pem");
        Files.writeString(certFile, "-----BEGIN CERTIFICATE-----\nnotbase64!!\n-----END CERTIFICATE-----\n");
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .endpoint("https://127.0.0.1:4317")
                .protocol("grpc")
                .serviceName("test-bad-cert")
                .clientCertificate(certFile)
                .enabled(true)
                .build());
        Files.deleteIfExists(certFile);
    }

    /** clientCertificate 文件含伪造 PEM 标记(非有效证书)应抛出 IllegalArgumentException */
    @Test
    void configClientCertValidLookingPem() throws Exception {
        Path certFile = Files.createTempFile("valid-looking-cert", ".pem");
        Files.writeString(certFile, "-----BEGIN CERTIFICATE-----\nMIIBdummyCertDataThatIsNotValidBase64\n-----END CERTIFICATE-----\n");
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .endpoint("https://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-valid-looking-cert").enabled(true)
                .clientCertificate(certFile)
                .clientPrivateKey(certFile)
                .build());
        Files.deleteIfExists(certFile);
    }

    /** clientPrivateKey 文件含证书 PEM(非私钥)应抛出 IllegalArgumentException */
    @Test
    void configClientKeyWrongPem() throws Exception {
        Path keyFile = Files.createTempFile("wrong-key", ".pem");
        Files.writeString(keyFile, "-----BEGIN CERTIFICATE-----\nMIIBdummy\n-----END CERTIFICATE-----\n");
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .endpoint("https://127.0.0.1:4317")
                .protocol("grpc")
                .serviceName("test-wrong-key")
                .clientPrivateKey(keyFile)
                .enabled(true)
                .build());
        Files.deleteIfExists(keyFile);
    }

    /** clientPrivateKey 文件含 BEGIN 但非 PRIVATE KEY 类型应抛出 IllegalArgumentException */
    @Test
    void configClientKeyPartialPem() throws Exception {
        Path keyFile = Files.createTempFile("partial-key", ".pem");
        Files.writeString(keyFile, "-----BEGIN EC-----\ndummydata\n-----END EC-----\n");
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .endpoint("https://127.0.0.1:4317")
                .protocol("grpc")
                .serviceName("test-partial-key")
                .clientPrivateKey(keyFile)
                .enabled(true)
                .build());
        Files.deleteIfExists(keyFile);
    }

    /** clientPrivateKey 文件有 BEGIN 但无 END 标记应抛出 IllegalArgumentException */
    @Test
    void configClientKeyNoEnd() throws Exception {
        Path keyFile = Files.createTempFile("no-end-key", ".pem");
        Files.writeString(keyFile, "-----BEGIN PRIVATE KEY-----\ndummydata\n");
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .endpoint("https://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-no-end-key").enabled(true)
                .clientPrivateKey(keyFile)
                .build());
        Files.deleteIfExists(keyFile);
    }

    /** clientPrivateKey 文件无 PEM 标记应抛出 IllegalArgumentException */
    @Test
    void configClientKeyNoPem() throws Exception {
        Path keyFile = Files.createTempFile("no-pem-key", ".pem");
        Files.writeString(keyFile, "just some data\n");
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .endpoint("https://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-no-pem-key").enabled(true)
                .clientPrivateKey(keyFile)
                .build());
        Files.deleteIfExists(keyFile);
    }

    /** clientPrivateKey 文件含伪造 PEM 标记(非有效私钥)应抛出 IllegalArgumentException */
    @Test
    void configClientKeyValidLookingPem() throws Exception {
        Path keyFile = Files.createTempFile("valid-looking-key", ".pem");
        Files.writeString(keyFile, "-----BEGIN PRIVATE KEY-----\nMIIEvAIBADANBgkqhkiG9w0BAQEFAASCBKYwggSiAgEAAoIBAQdummy\n-----END PRIVATE KEY-----\n");
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .endpoint("https://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-valid-looking-key").enabled(true)
                .clientPrivateKey(keyFile)
                .build());
        Files.deleteIfExists(keyFile);
    }

    /** clientCertificate 和 clientPrivateKey 均含伪造 PEM 标记应抛出 IllegalArgumentException */
    @Test
    void configClientCertAndKeyValidMarkers() throws Exception {
        Path certFile = Files.createTempFile("cert", ".pem");
        Path keyFile = Files.createTempFile("key", ".pem");
        Files.writeString(certFile, "-----BEGIN CERTIFICATE-----\nMIIBdummy\n-----END CERTIFICATE-----\n");
        Files.writeString(keyFile, "-----BEGIN PRIVATE KEY-----\nMIIEdummy\n-----END PRIVATE KEY-----\n");
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .endpoint("https://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-cert-and-key").enabled(true)
                .clientCertificate(certFile)
                .clientPrivateKey(keyFile)
                .build());
        Files.deleteIfExists(certFile);
        Files.deleteIfExists(keyFile);
    }

    // === Success paths with real throwaway certificate ===

    /** trustedCertificate 使用真实自签名证书在 https 上应构建成功 */
    @Test
    void configTrustedCertificateRealCert() throws Exception {
        Path certFile = Files.createTempFile("real-cert", ".pem");
        Files.writeString(certFile, CERT_PEM);
        try {
            assertDoesNotThrow(() -> SdkConfig.builder()
                    .endpoint("https://127.0.0.1:4317").protocol("grpc")
                    .serviceName("test-trusted-real").enabled(true)
                    .trustedCertificate(certFile).build());
        } finally {
            Files.deleteIfExists(certFile);
        }
    }

    /** clientCertificate + clientPrivateKey 使用真实自签名证书+私钥在 https 上应构建成功 */
    @Test
    void configClientCertAndKeyReal() throws Exception {
        Path certFile = Files.createTempFile("real-cert", ".pem");
        Path keyFile = Files.createTempFile("real-key", ".pem");
        Files.writeString(certFile, CERT_PEM);
        Files.writeString(keyFile, KEY_PEM);
        try {
            assertDoesNotThrow(() -> SdkConfig.builder()
                    .endpoint("https://127.0.0.1:4317").protocol("grpc")
                    .serviceName("test-client-real").enabled(true)
                    .clientCertificate(certFile).clientPrivateKey(keyFile).build());
        } finally {
            Files.deleteIfExists(certFile);
            Files.deleteIfExists(keyFile);
        }
    }

    /** trustedCertificate + clientCertificate + clientPrivateKey 全部配置在 https 上应构建成功 */
    @Test
    void configAllCertificatesReal() throws Exception {
        Path certFile = Files.createTempFile("real-cert", ".pem");
        Path keyFile = Files.createTempFile("real-key", ".pem");
        Files.writeString(certFile, CERT_PEM);
        Files.writeString(keyFile, KEY_PEM);
        try {
            assertDoesNotThrow(() -> SdkConfig.builder()
                    .endpoint("https://127.0.0.1:4317").protocol("grpc")
                    .serviceName("test-all-certs").enabled(true)
                    .trustedCertificate(certFile)
                    .clientCertificate(certFile).clientPrivateKey(keyFile).build());
        } finally {
            Files.deleteIfExists(certFile);
            Files.deleteIfExists(keyFile);
        }
    }
}
