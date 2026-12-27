package io.rstream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class GuestAccessTest {
  @ParameterizedTest
  @ValueSource(
      strings = {
        "a..b@example.org",
        ".alice@example.org",
        "alice.@example.org",
        "a,b@example.org",
        "foo:bar@example.org",
        "a(b)@example.org"
      })
  void rejectsMalformedRecipients(String address) {
    assertThatThrownBy(() -> GuestAccess.email(List.of(address), List.of()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageNotContaining(address);
  }

  @Test
  void countsUtf8BytesAndPreservesTheExactRecipient() {
    var local = "é".repeat(32);
    var domain = "a".repeat(63) + "." + "a".repeat(63) + "." + "b".repeat(61);
    var recipients =
        List.of(local + "@" + domain, "review.team+demo@example.org", "o'neil@example.org");
    var access = GuestAccess.email(recipients, List.of());
    assertThat(access.wire().getEmailsList()).containsExactlyElementsOf(recipients);
    assertThat(access.bounds()).containsEntry("emails", recipients);
    assertThatThrownBy(() -> GuestAccess.email(List.of(local + "é@example.org"), List.of()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> GuestAccess.email(List.of(local + "@" + domain + "b"), List.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
