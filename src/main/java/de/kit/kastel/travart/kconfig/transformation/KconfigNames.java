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

import de.kit.kastel.travart.kconfig.model.KconfigGraph;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigChoice;
import de.kit.kastel.travart.kconfig.model.nodes.menu.KconfigMenuNode;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.apache.commons.lang3.tuple.MutablePair;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.logicng.datastructures.Substitution;
import org.logicng.formulas.Formula;

/**
 * The names of symbols and choices in a Kconfig file. They contain only letters
 * without accents, digits and <code>_</code>, and are not a word of the Kconfig
 * language. A UVL feature can have any other name, for example <code>LHS/RHS</code>
 * or <code>select</code>. Such names are changed at the end of a transformation.
 */
public final class KconfigNames {

    /** Replaces every character that is not allowed. Change it here for all transformations. */
    public static final String DEFAULT_REPLACEMENT = "_";

    private static final Logger LOGGER = LogManager.getLogger();

    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9_]+");
    private static final Pattern INVALID_CHARACTER = Pattern.compile("[^A-Za-z0-9_]");

    /** The values of symbols and the words of the Kconfig language. */
    private static final Set<String> RESERVED = Set.of(
            "y",
            "n",
            "m",
            "allnoconfig_y",
            "bool",
            "boolean",
            "choice",
            "comment",
            "config",
            "def_bool",
            "def_hex",
            "def_int",
            "def_string",
            "def_tristate",
            "default",
            "defconfig_list",
            "depends",
            "endchoice",
            "endif",
            "endmenu",
            "env",
            "grsource",
            "gsource",
            "help",
            "hex",
            "if",
            "imply",
            "int",
            "mainmenu",
            "menu",
            "menuconfig",
            "modules",
            "on",
            "option",
            "optional",
            "orsource",
            "osource",
            "prompt",
            "range",
            "rsource",
            "select",
            "source",
            "string",
            "tristate",
            "visible");

    /** Added to the name of the bool symbol that switches a number or text on. */
    private static final String CHECK = "Check";

    private final Map<String, String> changed = new HashMap<>();
    private final Map<String, String> ofValues = new HashMap<>();
    private final Set<String> used;

    /**
     * Finds a name for all symbols and choices of a model. Menus and choices without
     * a name in Kconfig are not changed.
     *
     * @param replacement replaces every character that is not allowed
     */
    public KconfigNames(final KconfigGraph graph, final String replacement) {
        List<String> names = graph.nodes().values().stream()
                .filter(KconfigPrompts::canHavePrompt)
                .filter(n -> !(n instanceof KconfigChoice choice) || choice.isNamed())
                .map(KconfigNode::getName)
                .toList();
        // A valid name is never changed, also if another name would be the same afterwards
        used = new HashSet<>(graph.nodes().keySet());
        // Sorted, so that the numbers are always the same
        names.stream().filter(n -> !isValid(n)).sorted().forEach(name -> {
            String base = INVALID_CHARACTER.matcher(name).replaceAll(replacement);
            String result = findUnused(RESERVED.contains(base) ? base + replacement : base, base + replacement);
            changed.put(name, result);
            LOGGER.info("The name {} is not valid in Kconfig, it is written as {}", name, result);
        });
    }

    private String findUnused(String name, String nameWithNumber) {
        String result = name;
        for (int i = 2; !used.add(result); i++) {
            result = nameWithNumber + i;
        }
        return result;
    }

    /**
     * A number or text gets a second symbol, which is on if the feature is selected.
     * The value keeps the name of the feature, the new symbol is called
     * <code>NCheck</code>.
     */
    public void addCheck(final String name) {
        String ofValue = changed.getOrDefault(name, name);
        ofValues.put(name, ofValue);
        changed.put(name, findUnused(ofValue + CHECK, ofValue + CHECK));
    }

    /** Returns the new name of a symbol. */
    public String of(final String name) {
        return changed.getOrDefault(name, name);
    }

    /** Returns the new name of the symbol with the value of a number or text. */
    public String ofValue(final String name) {
        return ofValues.getOrDefault(name, of(name));
    }

    /** Returns the replacement if it can be a part of a Kconfig name. */
    public static String checkReplacement(final String replacement) {
        if (!VALID.matcher(replacement).matches()) {
            throw new IllegalArgumentException("The replacement is not valid in a Kconfig name: '" + replacement + "'");
        }
        return replacement;
    }

    private static boolean isValid(final String name) {
        return VALID.matcher(name).matches() && !RESERVED.contains(name);
    }

    /** Whether the symbol can be the one that was written for a feature with this name. */
    public static boolean isNameOf(final String symbol, final String feature) {
        if (isValid(feature)) {
            return symbol.matches(feature + "(" + CHECK + "\\d*)?");
        }
        // Every character that is not allowed was replaced, and a number can be added
        String pattern = Stream.of(INVALID_CHARACTER.split(feature, -1))
                .map(Pattern::quote)
                .collect(Collectors.joining("\\w*"));
        return symbol.matches(pattern + "\\w*");
    }

    /** Returns the formula with the new names. */
    public Formula rename(final Formula formula) {
        if (formula.variables().stream().noneMatch(v -> changed.containsKey(v.name()))) {
            return formula;
        }
        Substitution substitution = new Substitution();
        formula.variables().stream()
                .filter(v -> changed.containsKey(v.name()))
                .forEach(v -> substitution.addMapping(v, formula.factory().variable(changed.get(v.name()))));
        return formula.substitute(substitution);
    }

    /** Gives all nodes their new name. They must not be closed yet. */
    public void rename(final KconfigGraph graph) {
        if (changed.isEmpty()) {
            return;
        }
        // The collections find a node by its name, so they have to be filled again
        List<KconfigNode> nodes = List.copyOf(graph.nodes().values());
        List<Map.Entry<KconfigNode, MutablePair<Formula, Boolean>>> dependencies =
                List.copyOf(graph.dependencies().entries());
        graph.nodes().clear();
        graph.dependencies().clear();
        nodes.stream().filter(n -> changed.containsKey(n.getName())).forEach(n -> n.setName(changed.get(n.getName())));
        nodes.forEach(n -> graph.nodes().put(n.getName(), n));
        nodes.stream()
                .filter(KconfigMenuNode.class::isInstance)
                .map(KconfigMenuNode.class::cast)
                .forEach(KconfigMenuNode::updateContents);
        dependencies.forEach(d -> graph.dependencies()
                .put(
                        d.getKey(),
                        MutablePair.of(
                                rename(d.getValue().getLeft()), d.getValue().getRight())));
    }
}
