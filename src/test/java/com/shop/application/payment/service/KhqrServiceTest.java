package com.shop.application.payment.service;

import com.shop.application.storage.service.StorageService;
import com.shop.config.AppProperties;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class KhqrServiceTest {

    private static boolean isPng(byte[] b) {
        return b.length > 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G';
    }

    @Test
    void dynamicKhqrContainsAmountAndBillNumber() {
        AppProperties props = new AppProperties();
        props.setShopName("LS Beauty");
        props.getKhqr().setBakongAccountId("lsbeauty@aclb");
        props.getKhqr().setMerchantName("LS Beauty");
        props.getKhqr().setMerchantCity("Phnom Penh");

        KhqrService.PaymentQr qr = new KhqrService(props)
                .build("LSB-7F3K9Q", new BigDecimal("31.8"), Instant.now().plusSeconds(1800));

        assertThat(qr.kind()).isEqualTo(KhqrService.Kind.DYNAMIC);
        assertThat(qr.khqr()).startsWith("000201").contains("lsbeauty@aclb").contains("LSB-7F3K9Q").contains("31.8");
        assertThat(isPng(qr.png())).isTrue();
    }

    @Test
    void staticBankQrFromStorageIsReturned() {
        AppProperties props = new AppProperties();
        props.setShopName("LS Beauty");
        props.getKhqr().setStaticImageObject("khqr/static-test.png");

        StorageService storage = mock(StorageService.class);
        byte[] samplePng = new byte[]{(byte) 0x89, 'P', 'N', 'G', 1, 2, 3, 4, 5};
        when(storage.getBytes("khqr/static-test.png")).thenReturn(Optional.of(samplePng));

        KhqrService.PaymentQr qr = new KhqrService(props, storage)
                .build("LSB-7F3K9Q", new BigDecimal("31.80"), Instant.now().plusSeconds(1800));

        assertThat(qr.kind()).isEqualTo(KhqrService.Kind.STATIC);
        assertThat(qr.png()).isEqualTo(samplePng);
    }

    @Test
    void withoutConfigurationAPlaceholderImageIsReturned() {
        AppProperties props = new AppProperties();
        KhqrService.PaymentQr qr = new KhqrService(props)
                .build("LSB-AAAAAA", new BigDecimal("10"), Instant.now().plusSeconds(1800));
        assertThat(qr.kind()).isEqualTo(KhqrService.Kind.NONE);
        assertThat(qr.khqr()).isNull();
        assertThat(isPng(qr.png())).isTrue();
    }
}
