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
package de.kit.kastel.travart.kconfig.parser;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.antlr.runtime.Token;
import org.antlr.runtime.tree.CommonTree;
import org.antlr.runtime.tree.Tree;
import org.apache.commons.collections4.ListUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Merges all definitions of the same symbol into one, before the model is
 * created. In Kconfig, the symbol is there if the conditions of one definition
 * are met. The prompt, <code>default</code>, <code>select</code> and
 * <code>range</code> of a definition only count if its own conditions are met.
 */
final class KconfigDefinitions {

    private static final Logger LOGGER = LogManager.getLogger();

    private static final String NO_CONDITION = "";
    private static final String NEVER = "n";

    /**
     * @param symbol       the syntax tree of the definition
     * @param around       the menus, choices and <code>if</code> blocks around it,
     *                     the outer one first
     * @param isBelowOther whether it is written in a choice, but Kconfig shows it
     *                     below another symbol. So it is not a part of the choice
     */
    private record Definition(CommonTree symbol, List<CommonTree> around, boolean isBelowOther) {

        private boolean isPartOfChoice() {
            return choice() != null;
        }

        /** The choice that contains the symbol, or null. */
        private CommonTree choice() {
            return isBelowOther
                    ? null
                    : around.stream()
                            .filter(KconfigDefinitions::isChoice)
                            .findFirst()
                            .orElse(null);
        }

        /**
         * Returns the menus, blocks and conditions that are only valid for this
         * definition. The ones around a choice are also valid for its symbols.
         */
        private List<CommonTree> aroundWithout(int numberOfCommon) {
            return around.subList(isPartOfChoice() ? around.indexOf(choice()) + 1 : numberOfCommon, around.size());
        }
    }

    private final Map<String, List<Definition>> definitions = new LinkedHashMap<>();
    private final CommonTree file;

    private KconfigDefinitions(CommonTree file) {
        this.file = file;
        collect(file, List.of(), new ArrayDeque<>());
    }

    /** Changes the syntax tree of a file, so that every symbol is defined only once. */
    static void merge(final CommonTree file) {
        KconfigDefinitions all = new KconfigDefinitions(file);
        all.definitions.forEach((name, definitions) -> {
            if (definitions.size() > 1) {
                all.merge(name, definitions);
            }
        });
    }

    /** @param symbolsBefore the symbols of the same choice that the next one can be below */
    private void collect(CommonTree tree, List<CommonTree> around, Deque<String> symbolsBefore) {
        for (CommonTree child : childrenOf(tree)) {
            switch (child.getType()) {
                case LKCParser.CONFIG, LKCParser.MENUCONFIG -> {
                    String name = child.getChild(0).getText();
                    definitions
                            .computeIfAbsent(name, n -> new ArrayList<>())
                            .add(new Definition(child, around, isBelowOther(child, around, symbolsBefore)));
                    symbolsBefore.push(name);
                }
                case LKCParser.COMMENT -> isBelowOther(child, around, symbolsBefore);
                case LKCParser.IF -> collect(child, ListUtils.union(around, List.of(child)), symbolsBefore);
                case LKCParser.MENU, LKCParser.CHOICE ->
                    collect(child, ListUtils.union(around, List.of(child)), new ArrayDeque<>());
                case LKCParser.BLOCK -> collect(child, around, symbolsBefore);
                default -> {
                    // Not a definition
                }
            }
        }
    }

    private static boolean isBelowOther(CommonTree symbol, List<CommonTree> around, Deque<String> symbolsBefore) {
        return around.stream().anyMatch(KconfigDefinitions::isChoice)
                && TreeProcessor.isBelowSymbolBefore(
                        symbol,
                        symbolsBefore,
                        around.stream()
                                .filter(a -> a.getType() == LKCParser.IF)
                                .map(a -> a.getChild(0))
                                .toList());
    }

    private static boolean isChoice(Tree tree) {
        return tree.getType() == LKCParser.CHOICE;
    }

    private static List<CommonTree> childrenOf(Tree tree) {
        return ListUtils.emptyIfNull(((CommonTree) tree).getChildren()).stream()
                .map(CommonTree.class::cast)
                .toList();
    }

    private void merge(String name, List<Definition> all) {
        int numberOfCommon = countCommon(all);
        CommonTree merged = KconfigExpressions.parseSymbol(createText(name, all, numberOfCommon));
        if (all.stream().anyMatch(Definition::isPartOfChoice)) {
            mergeInChoice(name, all, merged);
            return;
        }
        // It is placed where the first definition is, but only inside of the common menus and blocks
        List<CommonTree> aroundFirst = all.getFirst().around;
        CommonTree position =
                aroundFirst.size() == numberOfCommon ? all.getFirst().symbol : aroundFirst.get(numberOfCommon);
        Tree parent = position.getParent();
        int index = position.getChildIndex();
        CommonTree replacement = new CommonTree();
        replacement.addChild(merged);
        if (position != all.getFirst().symbol) {
            remove(all.getFirst().symbol);
            replacement.addChild(position);
        }
        parent.replaceChildren(index, index, replacement);
        parent.freshenParentAndChildIndexes();
        all.stream().skip(1).forEach(d -> remove(d.symbol));
        LOGGER.info("The {} definitions of {} are merged into one", all.size(), name);
    }

    /** The symbol stays in the choice, also if it has other definitions outside. */
    private static void mergeInChoice(String name, List<Definition> all, CommonTree merged) {
        List<Definition> parts = all.stream().filter(Definition::isPartOfChoice).toList();
        if (parts.stream().anyMatch(d -> d.choice() != parts.getFirst().choice())) {
            throw new IllegalStateException(name + " is defined in more than one choice. This is not supported");
        }
        if (all.stream().filter(d -> !d.isPartOfChoice()).anyMatch(d -> hasOption(d.symbol, LKCParser.DEFAULT))) {
            LOGGER.warn(
                    "{} is a symbol of a choice. As in Kconfig, the default values of its other definitions have no effect",
                    name);
        }
        CommonTree position = parts.getFirst().symbol;
        all.stream().filter(d -> d.symbol != position).forEach(d -> remove(d.symbol));
        int index = position.getChildIndex();
        position.getParent().replaceChildren(index, index, merged);
        position.getParent().freshenParentAndChildIndexes();
        LOGGER.info("The {} definitions of {} are merged into one", all.size(), name);
    }

    private static boolean hasOption(CommonTree symbol, int type) {
        return childrenOf(symbol).stream().anyMatch(o -> o.getType() == type);
    }

    /** Counts the menus and blocks that contain all definitions. A choice is left out, see {@link Definition}. */
    private static int countCommon(List<Definition> all) {
        List<CommonTree> first = all.getFirst().around;
        int result = 0;
        while (result < first.size() && !isChoice(first.get(result))) {
            CommonTree next = first.get(result);
            if (!all.stream().allMatch(d -> d.around.contains(next))) {
                break;
            }
            result++;
        }
        return result;
    }

    private static void remove(CommonTree symbol) {
        Tree parent = symbol.getParent();
        parent.deleteChild(symbol.getChildIndex());
        parent.freshenParentAndChildIndexes();
    }

    /** Returns the merged definition in the syntax of Kconfig. */
    private static String createText(String name, List<Definition> all, int numberOfCommon) {
        List<String> conditions =
                all.stream().map(d -> conditionOf(d, numberOfCommon)).toList();
        boolean isInChoice = all.stream().anyMatch(Definition::isPartOfChoice);
        boolean isSameCondition = conditions.stream().distinct().count() == 1;
        Set<String> prompts = new LinkedHashSet<>();
        List<String> visible = new ArrayList<>();
        StringBuilder options = new StringBuilder();
        for (int i = 0; i < all.size(); i++) {
            // The depends on line already contains a condition that is always the same
            String condition = isSameCondition ? NO_CONDITION : conditions.get(i);
            CommonTree prompt = null;
            for (CommonTree option : childrenOf(all.get(i).symbol)) {
                switch (option.getType()) {
                    case LKCParser.DEFAULT, LKCParser.SELECT, LKCParser.IMPLY, LKCParser.RANGE -> {
                        String keyword = option.getType() == LKCParser.DEFAULT ? "default" : option.getText();
                        String values = childrenOf(option).stream()
                                .filter(c -> c.getType() != LKCParser.IF)
                                .map(KconfigExpressions::conditionToText)
                                .collect(Collectors.joining(" "));
                        options.append(line(
                                keyword + " " + values, and(KconfigExpressions.readConditionText(option), condition)));
                    }
                    case LKCParser.OPTION, LKCParser.MODULES -> {
                        if (TreeProcessor.isModulesOption(option)) {
                            options.append(line(TreeProcessor.toModulesOption(option), NO_CONDITION));
                        }
                    }
                    default -> prompt = hasPrompt(option) ? option : prompt;
                }
            }
            if (prompt != null && isInChoice && !all.get(i).isPartOfChoice()) {
                LOGGER.warn(
                        "Error in the Kconfig file: {} is a symbol of a choice, but it has a prompt outside of it. "
                                + "This prompt is ignored",
                        name);
            } else if (prompt != null) {
                prompts.add(KconfigExpressions.conditionToText(prompt.getChild(0)));
                visible.add(and(
                        and(KconfigExpressions.readConditionText(prompt), visibleIf(all.get(i), numberOfCommon)),
                        condition));
            }
        }
        if (prompts.size() > 1) {
            LOGGER.warn("{} has different prompts: {}. Only the first one is used", name, String.join(", ", prompts));
        }
        String depends = or(conditions);
        StringBuilder result = new StringBuilder("config " + name + "\n");
        // A symbol without a type is as good as not defined
        result.append(typeOf(name, all));
        if (!prompts.isEmpty()) {
            String condition = or(visible);
            result.append(
                    line("prompt " + prompts.iterator().next(), condition.equals(depends) ? NO_CONDITION : condition));
        }
        result.append(options);
        if (!depends.isEmpty()) {
            result.append("\tdepends on ").append(depends).append('\n');
        }
        return result.toString();
    }

    private static String typeOf(String name, List<Definition> all) {
        List<String> types = all.stream()
                .map(d -> TreeProcessor.findType(d.symbol))
                .filter(t -> t != Token.INVALID_TOKEN_TYPE)
                .map(KconfigDefinitions::typeToText)
                .distinct()
                .toList();
        if (types.size() > 1) {
            throw new IllegalStateException(name + " is defined with different types: " + String.join(", ", types));
        }
        return types.isEmpty() ? "" : "\t" + types.getFirst() + "\n";
    }

    private static String typeToText(int type) {
        return switch (type) {
            case LKCParser.TRISTATE -> "tristate";
            case LKCParser.INT -> "int";
            case LKCParser.HEX -> "hex";
            case LKCParser.STRING -> "string";
            default -> "bool";
        };
    }

    private static boolean hasPrompt(CommonTree option) {
        return switch (option.getType()) {
            case LKCParser.PROMPT,
                    LKCParser.BOOL,
                    LKCParser.BOOLEAN,
                    LKCParser.TRISTATE,
                    LKCParser.INT,
                    LKCParser.HEX,
                    LKCParser.STRING ->
                option.getChildCount() > 0 && option.getChild(0).getType() != LKCParser.IF;
            default -> false;
        };
    }

    /** The own <code>depends on</code> lines and the conditions of all menus and blocks that are not common. */
    private static String conditionOf(Definition definition, int numberOfCommon) {
        String result = NO_CONDITION;
        for (CommonTree around : definition.aroundWithout(numberOfCommon)) {
            String condition =
                    switch (around.getType()) {
                        case LKCParser.IF -> KconfigExpressions.conditionToText(around.getChild(0));
                        // The symbol depends on another one of the choice, this already contains the conditions of the
                        // choice
                        case LKCParser.CHOICE -> NO_CONDITION;
                        default -> dependsOn(around);
                    };
            result = and(result, condition);
        }
        return and(result, dependsOn(definition.symbol));
    }

    /** The <code>visible if</code> lines of all menus that are not common. */
    private static String visibleIf(Definition definition, int numberOfCommon) {
        return definition.aroundWithout(numberOfCommon).stream()
                .filter(a -> a.getType() == LKCParser.MENU)
                .flatMap(m -> TreeProcessor.visibleIf(m).stream())
                .reduce(NO_CONDITION, KconfigDefinitions::and);
    }

    private static String dependsOn(CommonTree element) {
        return childrenOf(element).stream()
                .filter(o -> o.getType() == LKCParser.DEPENDS)
                .map(o -> KconfigExpressions.conditionToText(o.getChild(0)))
                .reduce(NO_CONDITION, KconfigDefinitions::and);
    }

    private static String line(String option, String condition) {
        return "\t" + option + (condition.isEmpty() ? "" : " if " + condition) + "\n";
    }

    private static String and(String left, String right) {
        String first = left == null || left.equals("y") ? NO_CONDITION : left;
        String second = right.equals("y") ? NO_CONDITION : right;
        if (first.equals(NEVER) || second.equals(NEVER)) {
            // The names in the other condition could create a dependency loop
            return NEVER;
        }
        if (first.isEmpty() || second.isEmpty() || first.equals(second)) {
            return first.isEmpty() ? second : first;
        }
        return brackets(first) + " && " + brackets(second);
    }

    /** Without a condition, one of the definitions always applies. */
    private static String or(List<String> conditions) {
        if (conditions.contains(NO_CONDITION)) {
            return NO_CONDITION;
        }
        List<String> possible =
                conditions.stream().filter(c -> !c.equals(NEVER)).distinct().toList();
        return switch (possible.size()) {
            case 0 -> NEVER;
            case 1 -> possible.getFirst();
            default -> possible.stream().map(KconfigDefinitions::brackets).collect(Collectors.joining(" || "));
        };
    }

    private static String brackets(String condition) {
        return condition.contains(" ") ? "(" + condition + ")" : condition;
    }
}
