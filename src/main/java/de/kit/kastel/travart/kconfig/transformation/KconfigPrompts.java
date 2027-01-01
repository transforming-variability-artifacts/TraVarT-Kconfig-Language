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
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigChoice;
import de.kit.kastel.travart.kconfig.model.nodes.menu.KconfigMenuNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigValueNode;
import de.vill.model.Feature;
import java.util.List;

/**
 * Stores the prompt of a Kconfig symbol or choice in a UVL feature and reads it
 * back.
 * <ul>
 * <li>With a prompt: attribute <code>prompt 'Text'</code></li>
 * <li>Condition of the prompt: attribute <code>visible 'A &amp;&amp; !B'</code></li>
 * <li>Without a prompt: attribute <code>hidden</code>, because the user cannot
 * choose the symbol</li>
 * </ul>
 */
public final class KconfigPrompts {

    public static final String PROMPT_ATTRIBUTE = "prompt";
    public static final String CONDITION_ATTRIBUTE = "visible";
    /** The condition for all prompts in a menu. */
    public static final String MENU_CONDITION_ATTRIBUTE = "visibleIf";

    private KconfigPrompts() {}

    /** Writes the prompt and its condition to a feature. */
    public static void addToFeature(final KconfigNode node, final Feature feature) {
        if (node instanceof KconfigMenuNode menu && !menu.getVisibleIf().isEmpty()) {
            TraVarTUtils.addAttribute(
                    feature,
                    MENU_CONDITION_ATTRIBUTE,
                    toUvlText(String.join(KconfigDefaults.SEPARATOR, menu.getVisibleIf())));
        }
        if (node.getPrompt() != null) {
            TraVarTUtils.addAttribute(feature, PROMPT_ATTRIBUTE, toUvlText(node.getPrompt()));
            if (node.getPromptCondition() != null) {
                TraVarTUtils.addAttribute(feature, CONDITION_ATTRIBUTE, toUvlText(node.getPromptCondition()));
            }
        } else if (canHavePrompt(node)) {
            TraVarTUtils.setHidden(feature, true);
        }
    }

    /** A menu has no prompt of its own, its name is the text. */
    public static boolean canHavePrompt(final KconfigNode node) {
        return node instanceof KconfigValueNode || node instanceof KconfigChoice;
    }

    /** Reads the prompt and its condition from a feature. */
    public static void addToNode(final Feature feature, final KconfigNode node) {
        node.setPrompt(fromFeature(feature));
        if (node.getPrompt() != null
                && TraVarTUtils.getAttributeValue(feature, CONDITION_ATTRIBUTE) instanceof String text) {
            node.setPromptCondition(text);
        }
    }

    /** Reads the <code>visible if</code> lines of a menu. */
    public static List<String> visibleIfFromFeature(final Feature feature) {
        return TraVarTUtils.getAttributeValue(feature, MENU_CONDITION_ATTRIBUTE) instanceof String text
                ? KconfigDefaults.split(text)
                : List.of();
    }

    /**
     * Returns the prompt for a feature: its attribute, or its name if it has no
     * such attribute.
     *
     * @return the prompt, or null for a hidden feature without the attribute
     */
    public static String fromFeature(final Feature feature) {
        Object prompt = TraVarTUtils.getAttributeValue(feature, PROMPT_ATTRIBUTE);
        if (prompt != null) {
            return prompt.toString();
        }
        return TraVarTUtils.isHidden(feature) ? null : feature.getFeatureName();
    }

    /**
     * UVL texts cannot contain a single quote and cannot be empty. Remove this
     * method when the UVL library can write them (issue 7 in the project notes).
     */
    public static String toUvlText(final String text) {
        return text.isEmpty() ? " " : text.replace('\'', '\u2019');
    }
}
