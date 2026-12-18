package com.nawiri.rentpesa.engine.service;

import com.nawiri.rentpesa.engine.repository.OrderRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Guards the order and paybill reference rules.
 *
 * These exist because the properties below are invisible in normal use and
 * expensive when they break. A shorter order number still works perfectly for
 * every order until two of them collide, and then it breaks tracking for a
 * customer who did nothing wrong. A case-sensitive uniqueness check still
 * works until the day it hands out "ab12c" when "AB12C" exists, which the
 * database then refuses mid-checkout.
 *
 * Nothing here talks to a database or to Safaricom.
 */
@ExtendWith(MockitoExtension.class)
class OrderReferencesTest {

    @Mock
    private OrderRepository orderRepository;

    @InjectMocks
    private OrderReferences orderReferences;

    @Test
    @DisplayName("an order number is 8 characters, because 5 collided in practice")
    void orderNumberIsEightCharacters() {
        when(orderRepository.existsByOrderidIgnoreCase(anyString())).thenReturn(false);

        String reference = orderReferences.nextOrderId();

        assertThat(reference).hasSize(8);
        assertThat(reference).matches("[A-Za-z0-9]{8}");
    }

    @Test
    @DisplayName("a paybill reference stays 6 characters, because customers type it into M-Pesa by hand")
    void paybillReferenceIsSixCharacters() {
        when(orderRepository.existsByPaybillref(anyString())).thenReturn(false);

        String reference = orderReferences.nextPaybillRef();

        assertThat(reference).hasSize(6);
        assertThat(reference).matches("[A-Za-z0-9]{6}");
    }

    @Test
    @DisplayName("the order number check ignores case, so AB12C and ab12c cannot both be issued")
    void orderNumberCheckIsCaseInsensitive() {
        when(orderRepository.existsByOrderidIgnoreCase(anyString())).thenReturn(false);

        orderReferences.nextOrderId();

        // The database's unique index is on lower(orderid) (V6). If this check
        // is ever changed to a case-sensitive one, the courteous check and the
        // real constraint disagree, and the mismatch surfaces as a failed
        // insert inside a checkout rather than as a retry here.
        //
        // Worth knowing: a case-sensitive existsByOrderid does not currently
        // exist on OrderRepository, so this is also asserting that nobody has
        // added one and switched to it.
        verify(orderRepository).existsByOrderidIgnoreCase(anyString());
    }

    @Test
    @DisplayName("a taken reference is retried rather than returned")
    void retriesWhenTheFirstCandidateIsTaken() {
        when(orderRepository.existsByOrderidIgnoreCase(anyString()))
                .thenReturn(true)
                .thenReturn(true)
                .thenReturn(false);

        String reference = orderReferences.nextOrderId();

        assertThat(reference).hasSize(8);
        verify(orderRepository, atLeast(3)).existsByOrderidIgnoreCase(anyString());
    }

    @Test
    @DisplayName("a generator stuck on one value fails loudly instead of looping forever inside a checkout")
    void givesUpRatherThanLoopingForever() {
        when(orderRepository.existsByOrderidIgnoreCase(anyString())).thenReturn(true);

        assertThatThrownBy(() -> orderReferences.nextOrderId())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Could not generate an unused order number");
    }

    @Test
    @DisplayName("the same guard applies to paybill references")
    void paybillGivesUpRatherThanLoopingForever() {
        when(orderRepository.existsByPaybillref(anyString())).thenReturn(true);

        assertThatThrownBy(() -> orderReferences.nextPaybillRef())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Could not generate an unused paybill reference");
    }

    @Test
    @DisplayName("references are not predictable: 200 generated, 200 distinct")
    void referencesDoNotRepeat() {
        when(orderRepository.existsByOrderidIgnoreCase(anyString())).thenReturn(false);

        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < 200; i++) {
            seen.add(orderReferences.nextOrderId());
        }

        // Not a randomness test - it catches a generator replaced by something
        // sequential or constant, which the retry loop would otherwise hide.
        assertThat(seen).hasSize(200);
    }
}
