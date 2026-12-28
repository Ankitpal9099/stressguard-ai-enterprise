package com.stressguard.checkin;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

/**
 * Reads a JSON number only if it is a whole number written as one (3, not 2.5, not 3.0, not "3"). By default the JSON reader
 * would turn 2.5 into 2 without a word, which would store something the person did not type. Here such a value is refused
 * and the person is told. It is used on the two 1-to-5 answers of the check-in only.
 */
final class WholeNumber extends ValueDeserializer<Integer> {

    @Override
    public Integer deserialize(JsonParser parser, DeserializationContext context) {
        if (parser.currentToken() != JsonToken.VALUE_NUMBER_INT) {
            return (Integer) context.handleUnexpectedToken(Integer.class, parser);
        }
        return parser.getIntValue();
    }
}
