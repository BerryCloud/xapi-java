/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.jackson;

import java.util.Locale;
import java.util.MissingResourceException;
import java.util.Set;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.KeyDeserializer;
import tools.jackson.databind.deser.std.StdDeserializer;

/**
 * Strict Locale deserializer.
 *
 * @author István Rátkai (Selindek)
 */
public class StrictLocaleDeserializer extends StdDeserializer<Locale> {

  private static final long serialVersionUID = 7182941951585541965L;

  // Numeric region subtags in the IANA Language Subtag Registry (RFC 5646, section 2.2.4).
  // https://www.iana.org/assignments/language-subtag-registry/language-subtag-registry
  private static final Set<String> NUMERIC_REGIONS =
      Set.of(
          "001", "002", "003", "005", "009", "011", "013", "014", "015", "017", "018", "019", "021",
          "029", "030", "034", "035", "039", "053", "054", "057", "061", "142", "143", "145", "150",
          "151", "154", "155", "202", "419");

  /** Default constructor. */
  public StrictLocaleDeserializer() {
    super(String.class);
  }

  /** {@inheritDoc} */
  @Override
  public Locale deserialize(JsonParser jsonParser, DeserializationContext deserializationContext) {
    if (jsonParser.currentToken() != JsonToken.VALUE_STRING) {
      throw deserializationContext.wrongTokenException(
          jsonParser,
          (JavaType) null,
          JsonToken.VALUE_STRING,
          "Attempted to parse non-String value to Locale");
    }

    return validateLocale(jsonParser.getString(), deserializationContext);
  }

  static Locale validateLocale(String localeString, DeserializationContext deserializationContext)
      throws DatabindException {

    var locale = Locale.forLanguageTag(localeString);

    try {
      locale.getISO3Language();
      // Registered numeric regions have no ISO alpha-3 country code.
      if (!NUMERIC_REGIONS.contains(locale.getCountry())) {
        locale.getISO3Country();
      }
    } catch (final MissingResourceException _) {
      locale = null;
    }
    // test the validity of the whole key
    if (locale == null || !locale.toLanguageTag().equalsIgnoreCase(localeString)) {
      throw deserializationContext.weirdStringException(
          localeString, Locale.class, "Invalid locale");
    }
    return locale;
  }

  /**
   * Strict Locale Key deserializer.
   *
   * @author István Rátkai (Selindek)
   */
  public static class StrictLocaleKeyDeserializer extends KeyDeserializer {

    /** {@inheritDoc} */
    @Override
    public Object deserializeKey(String key, DeserializationContext deserializationContext) {

      return validateLocale(key, deserializationContext);
    }
  }
}
