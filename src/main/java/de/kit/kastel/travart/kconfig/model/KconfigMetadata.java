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
package de.kit.kastel.travart.kconfig.model;

import de.vill.model.Cardinality;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tells how an element of a model that was written in UVL was transformed to
 * Kconfig, so that the way back can restore the structure. It is written as a
 * comment directly above the element, for example
 * <code># travart: alternative Engine</code>. Kconfig ignores it.
 *
 * @param kind    what the element is
 * @param lower   the lower bound of the group
 * @param upper   the upper bound of the group
 * @param feature the name of the feature that has the group or value. For
 *                {@link Kind#FEATURE} and {@link Kind#CONSTRAINT}, it is the feature or
 *                constraint as it is written in UVL. For the root, it is null
 * @param number  the position, if the feature has several groups of this kind
 */
public record KconfigMetadata(Kind kind, int lower, int upper, String feature, int number) {

    /** The start of every comment with metadata. */
    public static final String PREFIX = "# travart: ";

    private static final String ROOT = "root";
    private static final String FEATURE = "feature ";
    private static final String CONSTRAINT = "constraint ";
    private static final Pattern GROUP =
            Pattern.compile("(or|alternative|value|\\[(\\d{1,9})\\.\\.(\\d{1,9})])\\s+(\\w+)(?:\\s+(\\d{1,9}))?");

    /** The meaning of an element. */
    public enum Kind {
        /** The symbol is the root feature. */
        ROOT,
        /** The choice is only a helper for an alternative group. */
        ALTERNATIVE,
        /** The symbol belongs to an or group. */
        OR,
        /**
         * The symbol belongs to a group with this cardinality. For [0..1], there is a
         * choice, and it is only a helper.
         */
        CARDINALITY,
        /** The symbol is only the value of a number or text, which has another symbol to switch it on. */
        VALUE,
        /** Kconfig cannot store the feature without losing something. */
        FEATURE,
        /** Kconfig cannot express this constraint. It belongs to the model, and is written at the root. */
        CONSTRAINT
    }

    /** Returns the metadata of the root feature. */
    public static KconfigMetadata root() {
        return new KconfigMetadata(Kind.ROOT, 1, 1, null, 1);
    }

    /** Returns the metadata of an alternative group. */
    public static KconfigMetadata alternative(final String feature) {
        return new KconfigMetadata(Kind.ALTERNATIVE, 1, 1, feature, 1);
    }

    /** Returns the metadata of an or group. */
    public static KconfigMetadata or(final String feature, final int number) {
        return new KconfigMetadata(Kind.OR, 1, Integer.MAX_VALUE, feature, number);
    }

    /** Returns the metadata of a group with a cardinality. */
    public static KconfigMetadata cardinality(final Cardinality cardinality, final String feature, final int number) {
        return new KconfigMetadata(Kind.CARDINALITY, cardinality.lower, cardinality.upper, feature, number);
    }

    /** Returns the metadata of the value of a number or text. */
    public static KconfigMetadata value(final String feature) {
        return new KconfigMetadata(Kind.VALUE, 1, 1, feature, 1);
    }

    /** Returns the metadata of a feature, for example <code>Real Weight {cost 80}</code>. */
    public static KconfigMetadata feature(final String text) {
        return new KconfigMetadata(Kind.FEATURE, 1, 1, text, 1);
    }

    /** Returns the metadata of a constraint, for example <code>A => sum(cost) &lt; 6</code>. */
    public static KconfigMetadata constraint(final String text) {
        return new KconfigMetadata(Kind.CONSTRAINT, 1, 1, text, 1);
    }

    /** Returns nothing if the text is not valid. */
    public static Optional<KconfigMetadata> parse(final String text) {
        if (ROOT.equals(text.strip())) {
            return Optional.of(root());
        }
        if (text.strip().startsWith(FEATURE)) {
            return Optional.of(feature(text.strip().substring(FEATURE.length()).strip()));
        }
        if (text.strip().startsWith(CONSTRAINT)) {
            return Optional.of(
                    constraint(text.strip().substring(CONSTRAINT.length()).strip()));
        }
        Matcher matcher = GROUP.matcher(text.strip());
        if (!matcher.matches()) {
            return Optional.empty();
        }
        String feature = matcher.group(4);
        int number = matcher.group(5) == null ? 1 : Integer.parseInt(matcher.group(5));
        return switch (matcher.group(1)) {
            case "or" -> Optional.of(or(feature, number));
            case "value" -> number == 1 ? Optional.of(value(feature)) : Optional.empty();
            case "alternative" -> number == 1 ? Optional.of(alternative(feature)) : Optional.empty();
            default -> {
                int lower = Integer.parseInt(matcher.group(2));
                int upper = Integer.parseInt(matcher.group(3));
                yield lower > upper
                        ? Optional.empty()
                        : Optional.of(cardinality(new Cardinality(lower, upper), feature, number));
            }
        };
    }

    /** Returns the text after {@link #PREFIX}. */
    @Override
    public String toString() {
        String group =
                switch (kind) {
                    case ROOT -> ROOT;
                    case ALTERNATIVE -> "alternative " + feature;
                    case OR -> "or " + feature;
                    case VALUE -> "value " + feature;
                    case FEATURE -> FEATURE + feature;
                    case CONSTRAINT -> CONSTRAINT + feature;
                    case CARDINALITY -> new Cardinality(lower, upper) + " " + feature;
                };
        return number == 1 ? group : group + " " + number;
    }
}
