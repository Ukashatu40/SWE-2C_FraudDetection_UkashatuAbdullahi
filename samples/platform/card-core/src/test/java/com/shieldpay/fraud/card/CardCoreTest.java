package com.shieldpay.fraud.card;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shieldpay.fraud.architecture.HexagonalRules;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CardCoreTest {

    /** Test numbers that the networks publish. They belong to nobody. */
    private static final String VISA = "4111111111111111";
    private static final String AMEX = "378282246310005";

    private static byte[] key(int seed) {
        byte[] key = new byte[32];
        Arrays.fill(key, (byte) seed);
        return key;
    }

    private static final Keyring FIRST = new Keyring(1, Map.of(1, key(1)));
    private static final Keyring BOTH = new Keyring(2, Map.of(1, key(1), 2, key(2)));

    /** The database of links, as a map. Returns the name of the card. */
    private static String see(Map<String, String> links, Keyring keys, String number, boolean token, String accountReference) {
        CardIdentity.Candidates c = new CardIdentity(keys).candidates(CardNumber.of(number), token, Optional.ofNullable(accountReference));
        Map<String, String> known = new HashMap<>(links);
        known.keySet().retainAll(c.hashes());
        String name = CardIdentity.name(c, known);
        c.hashes().forEach(h -> links.putIfAbsent(h, name));
        return name;
    }

    @Test
    void onlyRealCardNumbersAreAcceptedAndNoMessageQuotesThem() {
        assertThat(CardNumber.of(VISA)).hasToString("41111111****1111");
        assertThat(CardNumber.of(AMEX)).hasToString("378282*****0005");
        for (String bad : new String[] {"", "4111111111111112", "411111111111111x", "41111111111", "٤١١١١١١١١١١١١١١١"}) {
            assertThatThrownBy(() -> CardNumber.of(bad)).hasMessage("not a card number");
        }
    }

    @Test
    void theHashIsPlainHmacSoThatAnotherLanguageCanCheckIt() throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key(1), "HmacSHA256"));
        String expected = "k1_" + Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(("pan\0" + VISA).getBytes(StandardCharsets.UTF_8)));
        assertThat(FIRST.hash("pan", VISA)).isEqualTo(expected).doesNotContain(VISA);
        assertThat(FIRST.hash("token", VISA)).isNotEqualTo(expected);
        assertThat(BOTH.hash("pan", VISA)).startsWith("k2_");
    }

    @Test
    void aKeyChangeDoesNotChangeTheNameOfACard() {
        Map<String, String> links = new HashMap<>();
        String before = see(links, FIRST, VISA, false, null);
        String during = see(links, BOTH, VISA, false, null);
        String after = see(links, new Keyring(2, Map.of(2, key(2))), VISA, false, null); // version 1 is destroyed
        assertThat(during).isEqualTo(before).startsWith("k1_");
        assertThat(after).isEqualTo(before);
        assertThat(see(links, new Keyring(2, Map.of(2, key(2))), AMEX, false, null)).startsWith("k2_");
    }

    @Test
    void tokensOfOneCardGetOneNameOnlyWithTheAccountReference() {
        String tokenAtShop = "4895370012003478", tokenAtTravel = "4895370012003486";
        assertThat(see(new HashMap<>(), FIRST, tokenAtShop, true, null)).isNotEqualTo(see(new HashMap<>(), FIRST, tokenAtTravel, true, null));
        Map<String, String> links = new HashMap<>();
        String shop = see(links, FIRST, tokenAtShop, true, "V0010013022298169667504231315");
        assertThat(see(links, FIRST, tokenAtTravel, true, "V0010013022298169667504231315")).isEqualTo(shop);
        assertThat(see(links, FIRST, tokenAtShop, true, null)).as("later without the reference").isEqualTo(shop);
        assertThat(see(links, FIRST, VISA, false, "V0010013022298169667504231315")).as("the plastic card").isEqualTo(shop);
    }

    @Test
    void aCardThatAlreadyHasTwoNamesIsReported() {
        assertThat(CardIdentity.split(Map.of("h1", "a", "h2", "a"))).isFalse();
        assertThat(CardIdentity.split(Map.of("h1", "a", "h2", "b"))).isTrue();
    }

    @Test
    void personalValuesDoNotDependOnTheSpelling() {
        PersonalValues p = new PersonalValues(FIRST);
        assertThat(p.address("12, M.G. Road", "Flat 4", "560 001", "in")).isEqualTo(p.address("12  M G  ROAD", "flat-4", "560001", "IN"));
        assertThat(p.address("12 MG Road", "", "560001", "IN")).isNotEqualTo(p.address("13 MG Road", "", "560001", "IN"));
        assertThat(p.address("१२ गांधी मार्ग", "", "560001", "IN")).isNotEqualTo(p.address("१३ गांधी मार्ग", "", "560001", "IN"));
        assertThat(p.vpa(" Asha@OKBank ")).isEqualTo(p.vpa("asha@okbank"));
        assertThat(p.ip("2001:db8::1")).isEqualTo(p.ip("2001:0DB8:0:0:0:0:0:1"));
        assertThatThrownBy(() -> p.ip("example.org")).hasMessage("not an IP address");
        assertThatThrownBy(() -> p.ip("999.1.1.1")).hasMessage("not an IP address");
    }

    @Test
    void aBadKeyFileStopsTheStartWithoutShowingItsContent(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("card.json");
        Files.writeString(file, "{\"current\": 1, \"keys\": {\"1\": \"" + Base64.getEncoder().encodeToString(key(1)) + "\"}}");
        assertThat(Keyring.read(file).hash("pan", VISA)).isEqualTo(FIRST.hash("pan", VISA));
        assertThat(FIRST).hasToString("Keyring[1]");
        Files.writeString(file, "{\"current\": 1, \"keys\": {\"1\": \"c2hvcnQ=\"}}");
        assertThatThrownBy(() -> Keyring.read(file)).hasMessageContaining("cannot be used").hasNoCause();
        assertThatThrownBy(() -> new Keyring(2, Map.of(1, key(1)))).hasMessageContaining("current key version");
    }

    @Test
    void plainJavaOnly() {
        HexagonalRules.checkCore("com.shieldpay.fraud.card");
    }
}
