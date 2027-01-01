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
package de.kit.kastel.travart.kconfig.transformation;

import at.jku.cps.travart.core.helpers.TraVarTUtils;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.parser.KconfigExpressions;
import de.vill.model.Feature;
import de.vill.model.FeatureType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.apache.commons.collections4.ListUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.logicng.formulas.FormulaFactory;

/**
 * Stores the default values of a Kconfig symbol or choice in the attribute
 * <code>default</code> of a UVL feature and reads them back. The values keep the
 * Kconfig syntax, for example <code>default 'y if A; n'</code>.
 */
public final class KconfigDefaults {

    private static final Logger LOGGER = LogManager.getLogger();

    public static final String DEFAULT_ATTRIBUTE = "default";
    public static final String IMPLY_ATTRIBUTE = "imply";

    static final String SEPARATOR = "; ";

    private KconfigDefaults() {}

    /** Writes the lines <code>default</code> and <code>imply</code> to a feature. */
    public static void addToFeature(final KconfigNode node, final Feature feature) {
        if (!node.getDefaults().isEmpty()) {
            TraVarTUtils.addAttribute(
                    feature, DEFAULT_ATTRIBUTE, KconfigPrompts.toUvlText(String.join(SEPARATOR, node.getDefaults())));
        }
        if (!node.getImplied().isEmpty()) {
            TraVarTUtils.addAttribute(
                    feature, IMPLY_ATTRIBUTE, KconfigPrompts.toUvlText(String.join(SEPARATOR, node.getImplied())));
        }
    }

    /** Reads the <code>imply</code> lines, which suggest a value for other symbols. */
    public static List<String> impliedFromFeature(final Feature feature) {
        return TraVarTUtils.getAttributeValue(feature, IMPLY_ATTRIBUTE) instanceof String text
                ? split(text)
                : List.of();
    }

    /**
     * Returns the values in the syntax of Kconfig. In a UVL model, the attribute can
     * also be a number or a Boolean value, for example <code>default 4</code>.
     */
    public static List<String> fromFeature(final Feature feature) {
        FeatureType type = feature.getFeatureType() == null ? FeatureType.BOOL : feature.getFeatureType();
        return switch (TraVarTUtils.getAttributeValue(feature, DEFAULT_ATTRIBUTE)) {
            case null -> List.of();
            case String text -> split(text);
            case Boolean value when type == FeatureType.BOOL -> List.of(value ? "y" : "n");
            case Long number when type == FeatureType.INT && !isHex(feature) -> List.of(number.toString());
            // Kconfig has no negative numbers in this format
            case Long number
            when type == FeatureType.INT && number >= 0 ->
                List.of("0x" + Long.toHexString(number).toUpperCase(Locale.ROOT));
            case Object value -> {
                LOGGER.warn(
                        "The default value {} does not fit to the type of {}, it is lost",
                        value,
                        feature.getFeatureName());
                yield List.of();
            }
        };
    }

    private static boolean isHex(Feature feature) {
        return Boolean.TRUE.equals(TraVarTUtils.getAttributeValue(feature, KconfigNumbersAndTexts.HEX_ATTRIBUTE));
    }

    /**
     * Adds quotes to the values of a String feature. In a UVL model, a text is
     * normally written without them, for example <code>default 'two words'</code>. The
     * name of another feature stays as it is, because Kconfig uses its value.
     *
     * @param features the names of all features
     */
    public static List<String> quote(final List<String> values, final Set<String> features) {
        return values.stream()
                .map(value -> {
                    if (value.contains("\"")) {
                        return value;
                    }
                    String[] parts = value.split(" if ", 2);
                    String condition = parts.length == 2 && isCondition(parts[1]) ? " if " + parts[1] : "";
                    String text = condition.isEmpty() ? value : parts[0];
                    return (features.contains(text) ? text : "\"" + text.replace("\\", "\\\\") + "\"") + condition;
                })
                .toList();
    }

    /** The word can also be a part of the text, for example <code>only if you need it</code>. */
    private static boolean isCondition(String text) {
        try {
            KconfigExpressions.readCondition(text, new FormulaFactory());
            return true;
        } catch (IllegalStateException e) {
            return false;
        }
    }

    /** Adds the default values of one feature to another one. */
    public static void move(final Feature from, final Feature to) {
        List<String> values = ListUtils.union(fromFeature(to), fromFeature(from));
        if (!fromFeature(from).isEmpty()) {
            TraVarTUtils.addAttribute(to, DEFAULT_ATTRIBUTE, String.join(SEPARATOR, values));
        }
    }

    /** A text in quotes can contain the separator too. */
    static List<String> split(final String text) {
        List<String> result = new ArrayList<>();
        boolean isInQuotes = false;
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\\') {
                i++;
            } else if (text.charAt(i) == '"') {
                isInQuotes = !isInQuotes;
            } else if (!isInQuotes && text.startsWith(SEPARATOR, i)) {
                result.add(text.substring(start, i));
                start = i + SEPARATOR.length();
            }
        }
        result.add(text.substring(start));
        return result;
    }
}
