/*******************************************************************************
 * This Source Code Form is subject to the terms of the Mozilla
 * Public License, v. 2.0. If a copy of the MPL was not distributed
 * with this file, You can obtain one at
 * https://mozilla.org/MPL/2.0/.
 *
 * Contributors:
 * 	@author Kevin Feichtinger
 *
 * Copyright 2024 Karlsruhe Institute of Technology (KIT)
 * KASTEL - Dependability of Software-intensive Systems
 * All rights reserved
 *******************************************************************************/
package de.kit.kastel.travart.kconfig.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads Kconfig conditions over bool symbols: <code>!</code>, <code>&amp;&amp;</code>,
 * <code>||</code> and brackets. The constant <code>n</code> and unknown symbols
 * are false.
 */
final class KconfigExpression {

    private static final Pattern TOKEN = Pattern.compile("\\s*(\\|\\||&&|[()!]|\\w+)");

    private final List<String> tokens = new ArrayList<>();
    private int position;

    private KconfigExpression(String expression) {
        Matcher matcher = TOKEN.matcher(expression.strip());
        int end = 0;
        while (matcher.lookingAt()) {
            tokens.add(matcher.group(1));
            end = matcher.end();
            matcher.region(end, matcher.regionEnd());
        }
        if (end != expression.strip().length()) {
            throw new IllegalArgumentException("Invalid Kconfig expression: " + expression);
        }
    }

    static Predicate<Set<String>> parse(String expression) {
        KconfigExpression reader = new KconfigExpression(expression);
        Predicate<Set<String>> result = reader.or();
        if (reader.position != reader.tokens.size()) {
            throw new IllegalArgumentException("Invalid Kconfig expression: " + expression);
        }
        return result;
    }

    private Predicate<Set<String>> or() {
        Predicate<Set<String>> result = and();
        while (accept("||")) {
            result = result.or(and());
        }
        return result;
    }

    private Predicate<Set<String>> and() {
        Predicate<Set<String>> result = not();
        while (accept("&&")) {
            result = result.and(not());
        }
        return result;
    }

    private Predicate<Set<String>> not() {
        if (accept("!")) {
            return not().negate();
        }
        if (accept("(")) {
            Predicate<Set<String>> result = or();
            if (!accept(")")) {
                throw new IllegalArgumentException("Missing bracket in " + tokens);
            }
            return result;
        }
        if (position == tokens.size() || !tokens.get(position).matches("\\w+")) {
            throw new IllegalArgumentException("Missing symbol in " + tokens);
        }
        String symbol = tokens.get(position++);
        return symbol.equals("y") ? selected -> true : selected -> selected.contains(symbol);
    }

    private boolean accept(String token) {
        if (position < tokens.size() && tokens.get(position).equals(token)) {
            position++;
            return true;
        }
        return false;
    }
}
