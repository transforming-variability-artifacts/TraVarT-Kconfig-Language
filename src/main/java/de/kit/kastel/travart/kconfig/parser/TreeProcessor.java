/*******************************************************************************
 * This Source Code Form is subject to the terms of the Mozilla
 * Public License, v. 2.0. If a copy of the MPL was not distributed
 * with this file, You can obtain one at
 * https://mozilla.org/MPL/2.0/.
 *
 * Contributors:
 * 	@author Kaan Berk Yaman
 * 	@author Kevin Feichtinger
 *
 * Copyright 2024 Karlsruhe Institute of Technology (KIT)
 * KASTEL - Dependability of Software-intensive Systems
 * All rights reserved
 *******************************************************************************/
package de.kit.kastel.travart.kconfig.parser;

import de.kit.kastel.travart.kconfig.model.KconfigGraph;
import de.kit.kastel.travart.kconfig.model.KconfigMetadata;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.model.KconfigUnknownNode;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigBooleanChoice;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigChoice;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigTristateChoice;
import de.kit.kastel.travart.kconfig.model.nodes.menu.KconfigMenuNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigBooleanNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigHexNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigIntNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigStringNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigTristateNode;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.antlr.runtime.Token;
import org.antlr.runtime.tree.CommonTree;
import org.antlr.runtime.tree.Tree;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.collections4.ListUtils;
import org.apache.commons.collections4.PredicateUtils;
import org.apache.commons.collections4.multimap.ArrayListValuedHashMap;
import org.apache.commons.lang3.tuple.MutablePair;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.logicng.formulas.FType;
import org.logicng.formulas.Formula;
import org.logicng.formulas.FormulaFactory;
import org.logicng.formulas.Variable;

/** Creates the nodes and the dependencies of a model from the syntax tree of a Kconfig file. */
// TODO: Refactor into KconfigPostProcessor
public class TreeProcessor {

    private static final Logger LOGGER = LogManager.getLogger();

    private NamesFromTexts namesFromTexts;
    private String mainMenu;
    private final Map<Tree, List<KconfigMetadata>> metadata;

    /** @param metadata the comments with metadata, see {@link KconfigParserDispatcher#getMetadata()} */
    public TreeProcessor(final Map<Tree, List<KconfigMetadata>> metadata) {
        this.metadata = metadata;
    }

    private final FormulaFactory factory = KconfigExpressions.createFactory();
    /** The conditions of the <code>if</code> blocks around the current element, inside its menu or choice. */
    private Deque<Tree> ifBlocks = new ArrayDeque<>();

    private final KconfigGraph graph = new KconfigGraph(
            new LinkedHashMap<String, KconfigNode>(),
            new ArrayListValuedHashMap<KconfigNode, MutablePair<Formula, Boolean>>());

    /** Returns the nodes and dependencies that were found so far. */
    public KconfigGraph getGraph() {
        /*
         * if (graph.nodes().values().stream().anyMatch(e -> e.getType() ==
         * KconfigNodeType.UNKNOWN)) { throw new
         * IllegalStateException("Kconfig file incomplete: Undefined nodes appear in generated graph!"
         * ); }
         */
        return graph;
    }

    /** Returns the text of <code>mainmenu</code>, or null. */
    public String getMainMenu() {
        return mainMenu;
    }

    /** Adds the elements of a syntax tree to the graph. At the root, the comparisons are resolved and all nodes are closed. */
    public void processAST(CommonTree ast, KconfigMenuNode enclosingNode, boolean immediateEnclosure) {
        if (namesFromTexts == null) {
            KconfigDefinitions.merge(ast);
            namesFromTexts = new NamesFromTexts(ast);
        }
        if (null == ast.getParent()) {
            // This is the root of our parse tree. Traverse through the children
            // With only one statement in the file, the root is this statement itself
            List<?> statements = ast.isNil() ? ListUtils.emptyIfNull(ast.getChildren()) : List.of(ast);
            for (Object child : statements) {
                assert !immediateEnclosure;
                processStatement((CommonTree) child, null, false);
            }
            // Symbols without a type have no node
            graph.nodes().values().removeIf(Objects::isNull);
            resolveComparisons();
            // Close all nodes once we are done traversing
            graph.nodes().values().forEach((e) -> {
                e.close();
                if (e instanceof KconfigUnknownNode) {
                    LOGGER.warn("Symbol {} is used but not defined. Its value is always n", e.getName());
                }
            });
            // Sort dependencies according to heuristic (see rule 1)
            sortDependencies();
            return;
        }
        processStatement(ast, enclosingNode, immediateEnclosure);
    }

    private void processStatement(CommonTree ast, KconfigMenuNode enclosingNode, boolean immediateEnclosure) {
        switch (ast.getType()) {
            case LKCParser.CONFIG, LKCParser.MENUCONFIG:
                // "config" rule: Plain config symbol
                processConfigSymbol(ast, enclosingNode, immediateEnclosure);
                break;
            case LKCParser.CHOICE:
                processChoice(ast, enclosingNode, immediateEnclosure);
                break;
            case LKCParser.MENU:
                processMenu(ast, enclosingNode, immediateEnclosure);
                break;
            case LKCParser.IF:
                ifBlocks.addLast(ast.getChild(0));
                contentOfIf(ast).forEach(child -> processStatement(child, enclosingNode, immediateEnclosure));
                ifBlocks.removeLast();
                break;
            case LKCParser.MAINMENU:
                // As in Kconfig, the last one is used
                mainMenu = readPrompt(ast);
                break;
            default:
                // All other statements, such as comments, are not part of the model
                break;
        }
    }

    private static List<CommonTree> contentOfIf(CommonTree ifBlock) {
        List<?> content = ifBlock.getChildCount() > 1 ? ((CommonTree) ifBlock.getChild(1)).getChildren() : null;
        return ListUtils.emptyIfNull(content).stream()
                .map(CommonTree.class::cast)
                .toList();
    }

    /**
     * In Kconfig, an <code>if</code> block is a short form of <code>depends on</code>
     * for every element in it. The content of a menu or choice does not need this,
     * because it already depends on the menu or choice.
     */
    private void addIfBlocks(KconfigNode node) {
        if (node != null && !ifBlocks.isEmpty()) {
            ifBlocks.forEach(condition -> addDependency(node, KconfigExpressions.read(condition, factory), false));
            node.setIfBlocks(
                    ifBlocks.stream().map(KconfigExpressions::conditionToText).toList());
        }
    }

    /** This is only possible at the end, when the types of all symbols are known. */
    private void resolveComparisons() {
        graph.dependencies().keySet().forEach(node -> graph.dependencies()
                .get(node)
                .forEach(d -> d.setLeft(KconfigComparison.resolve(d.getLeft(), graph))));
        for (KconfigNode node : graph.nodes().values()) {
            // The blocks have to be the same as the dependencies
            node.setIfBlocks(node.getIfBlocks().stream()
                    .map(block -> {
                        Formula condition = KconfigExpressions.readCondition(block, factory);
                        Formula resolved = KconfigComparison.resolve(condition, graph);
                        return resolved.equals(condition) ? block : KconfigExpressions.write(resolved);
                    })
                    .toList());
        }
    }

    private void sortDependencies() {
        for (KconfigNode currentNode : graph.nodes().values()) {
            //			graph.dependencies().get(currentNode).sort(Comparator.comparingInt(cs ->
            // calculateNodeDepth(cs.getLeft())));
        }
    }

    private int calculateNodeDepth(KconfigNode node) {
        return calculateNodeDepth(node, List.of());
    }

    private int calculateNodeDepth(KconfigNode node, List<KconfigNode> alreadyVisited) {
        // FIXME Cycle detection broken with new dependency structure (pair mapping with true/false)
        // Need to differ between reverse and forward dependencies
        int minimumParentDepth = 0;
        for (Formula depExp :
                graph.dependencies().get(node).stream().map(e -> e.getLeft()).toList()) {
            List<KconfigNode> dependees = extractNodes(depExp, graph);
            if (!Collections.disjoint(alreadyVisited, dependees)) {
                throw new IllegalStateException("Graph contains cyclic dependencies! Transformation halted.");
            }
            int maxParentDepth = dependees.stream()
                    .mapToInt(e -> calculateNodeDepth(e, ListUtils.union(alreadyVisited, List.of(node))))
                    .max()
                    .getAsInt();
            if (minimumParentDepth == 0 || maxParentDepth < minimumParentDepth) {
                minimumParentDepth = maxParentDepth;
            }
        }
        // TODO Re-implement handling of menuconfig symbols after model rewrite
        return 1 + minimumParentDepth;
        // Manipulate depth value to favour dependency paths with menuconfig symbols
    }

    /** Returns the nodes that are used in a condition. Symbols that the graph does not have are left out. */
    public static List<KconfigNode> extractNodes(Formula exp, KconfigGraph graph) {
        List<KconfigNode> corrNodes = new ArrayList<>();
        for (Variable var : exp.variables()) {
            corrNodes.add(graph.nodes().get(var.toString()));
        }
        CollectionUtils.filter(corrNodes, PredicateUtils.notNullPredicate());
        return corrNodes;
    }

    private void processMenu(CommonTree ast, KconfigMenuNode enclosingNode, boolean immediateEnclosure) {
        // Handling of placeholders shouldn't be necessary for menu blocks
        String text = readPrompt(ast);
        String nodeName = namesFromTexts.create(text);
        KconfigMenuNode cs = new KconfigMenuNode(nodeName, enclosingNode);
        if (!nodeName.equals(text)) {
            cs.setPrompt(text);
        }
        addIfBlocks(cs);
        cs.setVisibleIf(visibleIf(ast));
        Deque<Tree> ifBlocksOutside = ifBlocks;
        ifBlocks = new ArrayDeque<>();
        for (Object child : ast.getChildren()) {
            CommonTree option = (CommonTree) child;
            switch (option.getType()) {
                case LKCParser.DEPENDS:
                    processDependency(cs, option, false);
                    break;
                case LKCParser.BLOCK:
                    // An empty menu has no list of children
                    for (Object subtrees : ListUtils.emptyIfNull(option.getChildren())) {
                        processAST((CommonTree) subtrees, cs, true);
                    }
                    break;
                default:
                    // The prompt and the "visible if" lines are already read
                    break;
            }
        }
        ifBlocks = ifBlocksOutside;
        if (immediateEnclosure) {
            enclosingNode.addContent(cs);
        }
        define(nodeName, cs);
    }

    /** Checks for the line <code>modules</code> or <code>option modules</code>. */
    static boolean isModulesOption(CommonTree option) {
        return option.getType() == LKCParser.MODULES
                || option.getType() == LKCParser.OPTION && option.getChild(0).getType() == LKCParser.MODULES;
    }

    static String toModulesOption(CommonTree option) {
        return option.getType() == LKCParser.MODULES
                ? option.getText()
                : option.getText() + " " + option.getChild(0).getText();
    }

    /** Returns the conditions of the <code>visible if</code> lines of a menu. */
    static List<String> visibleIf(CommonTree menu) {
        return menu.getChildren().stream()
                .map(CommonTree.class::cast)
                .filter(o -> o.getType() == LKCParser.VISIBLE)
                .map(KconfigExpressions::readConditionText)
                .toList();
    }

    private void processChoice(CommonTree ast, KconfigMenuNode enclosingNode, boolean immediateEnclosure) {
        boolean isNamed = ast.getChild(0).getType() == LKCParser.WORD;
        String nodeName = isNamed
                ? ast.getChild(0).getText()
                : namesFromTexts.create(Objects.requireNonNullElse(findPrompt(ast), ast.getText()));
        String prompt = null;
        String promptCondition = null;
        List<String> defaults = new ArrayList<>();
        Deque<String> symbolsBefore = new ArrayDeque<>();
        KconfigUnknownNode placeholder = findPlaceholder(nodeName);
        // The other options need the node, but the type does not have to be the first option
        KconfigChoice cs = findTypeOfChoice(ast) == LKCParser.TRISTATE
                ? new KconfigTristateChoice(nodeName, enclosingNode)
                : new KconfigBooleanChoice(nodeName, enclosingNode);
        cs.setNamed(isNamed);
        addIfBlocks(cs);
        Deque<Tree> ifBlocksOutside = ifBlocks;
        ifBlocks = new ArrayDeque<>();
        for (Object child : ast.getChildren()) {
            /*
             * We have to iterate over Objects because the CommonTree class does not have a
             * method that returns a list of its children as CommonTree instances.
             */
            CommonTree option = (CommonTree) child;
            /*
             * Instead of using magic strings, we retrieve token values off the static
             * fields of the generated Parser class.
             */
            switch (option.getType()) {
                case LKCParser.DEPENDS:
                    processDependency(cs, option, false);
                    break;
                case LKCParser.SELECT:
                    processDependency(cs, option, true);
                    break;
                case LKCParser.BOOL, LKCParser.BOOLEAN, LKCParser.TRISTATE:
                    if (readPrompt(option) != null) {
                        prompt = readPrompt(option);
                        promptCondition = KconfigExpressions.readConditionText(option);
                    }
                    break;
                case LKCParser.PROMPT:
                    prompt = readPrompt(option);
                    promptCondition = KconfigExpressions.readConditionText(option);
                    break;
                case LKCParser.DEFAULT:
                    defaults.add(KconfigExpressions.toText(option));
                    break;
                case LKCParser.CONFIG, LKCParser.COMMENT, LKCParser.IF:
                    processChoiceContent(option, cs, symbolsBefore, ifBlocksOutside, enclosingNode, immediateEnclosure);
                    break;
                case LKCParser.OPTIONAL:
                    cs.setOptional(true);
                    break;
                default:
                    // The name is already read, and everything else is not part of the model
                    break;
            }
        }
        cs.setPrompt(prompt);
        cs.setPromptCondition(promptCondition);
        cs.setDefaults(defaults);
        cs.setMetadata(metadata.getOrDefault(ast, List.of()));
        ifBlocks = ifBlocksOutside;
        if (Objects.nonNull(placeholder)) {
            redirectDependencies(placeholder, cs);
        }
        if (immediateEnclosure) {
            enclosingNode.addContent(cs);
        }
        define(nodeName, cs);
    }

    private void processChoiceContent(
            CommonTree statement,
            KconfigChoice choice,
            Deque<String> symbolsBefore,
            Deque<Tree> ifBlocksOutside,
            KconfigMenuNode enclosingNode,
            boolean immediateEnclosure) {
        if (statement.getType() == LKCParser.IF) {
            ifBlocks.addLast(statement.getChild(0));
            contentOfIf(statement)
                    .forEach(child -> processChoiceContent(
                            child, choice, symbolsBefore, ifBlocksOutside, enclosingNode, immediateEnclosure));
            ifBlocks.removeLast();
            return;
        }
        boolean isBelowOther = isBelowSymbolBefore(statement, symbolsBefore, ifBlocks);
        if (statement.getType() != LKCParser.CONFIG) {
            return;
        }
        if (isBelowOther) {
            // Kconfig shows it below the other symbol, it cannot be selected instead of it.
            // It is placed outside of the choice, so the blocks around the choice are needed too
            Deque<Tree> ifBlocksInside = ifBlocks;
            ifBlocks = new ArrayDeque<>(ifBlocksOutside);
            ifBlocks.addAll(ifBlocksInside);
            processConfigSymbol(statement, enclosingNode, immediateEnclosure);
            ifBlocks = ifBlocksInside;
        } else {
            processConfigSymbol(statement, choice, true);
        }
        symbolsBefore.push(statement.getChild(0).getText());
    }

    /**
     * A symbol that directly follows a symbol of the same choice and depends on it
     * is not part of the choice. The same is true for symbols that directly follow
     * this one.
     *
     * @param symbolsBefore the symbols that the next one can be below, the last one
     *                      first. All symbols that are finished are removed.
     * @param ifBlocks      the conditions of the blocks around the symbol
     */
    static boolean isBelowSymbolBefore(CommonTree symbol, Deque<String> symbolsBefore, Collection<Tree> ifBlocks) {
        while (!symbolsBefore.isEmpty() && !dependsOn(symbol, symbolsBefore.peek(), ifBlocks)) {
            symbolsBefore.pop();
        }
        return !symbolsBefore.isEmpty();
    }

    /** Checks the <code>if</code> blocks, the <code>depends on</code> lines and the condition of the prompt. */
    private static boolean dependsOn(CommonTree symbol, String name, Collection<Tree> ifBlocks) {
        if (ifBlocks.stream().anyMatch(condition -> KconfigExpressions.requires(condition, name))) {
            return true;
        }
        for (Object child : symbol.getChildren()) {
            CommonTree option = (CommonTree) child;
            if (option.getChildCount() == 0) {
                continue;
            }
            Tree last = option.getChild(option.getChildCount() - 1);
            boolean isRequired =
                    switch (option.getType()) {
                        case LKCParser.DEPENDS -> KconfigExpressions.requires(option.getChild(0), name);
                        case LKCParser.BOOL, LKCParser.BOOLEAN, LKCParser.TRISTATE, LKCParser.PROMPT ->
                            readPrompt(option) != null
                                    && last.getType() == LKCParser.IF
                                    && KconfigExpressions.requires(last.getChild(0), name);
                        default -> false;
                    };
            if (isRequired) {
                return true;
            }
        }
        return false;
    }

    private void processConfigSymbol(CommonTree ast, KconfigMenuNode enclosingNode, boolean immediateEnclosure) {
        String nodeName = ast.getChild(0).getText();
        String prompt = null;
        String promptCondition = null;
        List<String> defaults = new ArrayList<>();
        List<String> ranges = new ArrayList<>();
        List<String> implied = new ArrayList<>();
        KconfigUnknownNode placeholder = findPlaceholder(nodeName);
        // The other options need the node, but the type does not have to be the first option
        KconfigNode cs =
                switch (findType(ast)) {
                    case LKCParser.BOOL, LKCParser.BOOLEAN -> new KconfigBooleanNode(nodeName, enclosingNode);
                    case LKCParser.TRISTATE -> new KconfigTristateNode(nodeName, enclosingNode);
                    case LKCParser.INT -> new KconfigIntNode(nodeName, enclosingNode);
                    case LKCParser.HEX -> new KconfigHexNode(nodeName, enclosingNode);
                    case LKCParser.STRING -> new KconfigStringNode(nodeName, enclosingNode);
                    default -> null;
                };
        addIfBlocks(cs);
        for (Object child : ast.getChildren()) {
            /*
             * We have to iterate over Objects because the CommonTree class does not have a
             * method that returns a list of its children as CommonTree instances.
             */
            CommonTree option = (CommonTree) child;
            /*
             * Instead of using magic strings, we retrieve token values off the static
             * fields of the generated Parser class.
             */
            switch (option.getType()) {
                case LKCParser.DEPENDS:
                    processDependency(cs, option, false);
                    break;
                case LKCParser.SELECT:
                    processDependency(cs, option, true);
                    break;
                case LKCParser.BOOL,
                        LKCParser.BOOLEAN,
                        LKCParser.TRISTATE,
                        LKCParser.INT,
                        LKCParser.HEX,
                        LKCParser.STRING:
                    if (readPrompt(option) != null) {
                        prompt = readPrompt(option);
                        promptCondition = KconfigExpressions.readConditionText(option);
                    }
                    break;
                case LKCParser.PROMPT:
                    prompt = readPrompt(option);
                    promptCondition = KconfigExpressions.readConditionText(option);
                    break;
                case LKCParser.DEFAULT:
                    defaults.add(KconfigExpressions.toText(option));
                    break;
                case LKCParser.OPTION, LKCParser.MODULES:
                    if (cs instanceof KconfigBooleanNode symbol && isModulesOption(option)) {
                        symbol.setModulesOption(toModulesOption(option));
                    }
                    break;
                case LKCParser.IMPLY:
                    implied.add(KconfigExpressions.implyToText(option));
                    break;
                case LKCParser.RANGE:
                    ranges.add(KconfigExpressions.rangeToText(option));
                    break;
                default:
                    // The name is already read, and everything else is not part of the model
                    break;
            }
        }
        if (Objects.nonNull(cs)) {
            cs.setPrompt(prompt);
            cs.setPromptCondition(promptCondition);
            cs.setDefaults(defaults);
            cs.setImplied(implied);
            cs.setMetadata(metadata.getOrDefault(ast, List.of()));
        }
        if (cs instanceof KconfigIntNode number) {
            number.setRanges(ranges);
        }
        if (Objects.nonNull(placeholder) && Objects.nonNull(cs)) {
            redirectDependencies(placeholder, cs);
        }
        if (immediateEnclosure) {
            if (Objects.isNull(enclosingNode)) {
                throw new IllegalStateException("There is no menu or choice around the symbol " + nodeName);
            }
            // A symbol without a type has no node
            if (Objects.nonNull(cs)) {
                enclosingNode.addContent(cs);
            }
        }
        // Without a type, the symbol is as good as not defined
        define(nodeName, Objects.nonNull(cs) ? cs : placeholder);
    }

    /** Without an own type, a choice has the type of its first symbol. */
    private static int findTypeOfChoice(CommonTree choice) {
        int type = findType(choice);
        return type == Token.INVALID_TOKEN_TYPE ? findTypeOfFirstSymbol(choice.getChildren()) : type;
    }

    private static int findTypeOfFirstSymbol(List<?> statements) {
        for (Object child : statements) {
            CommonTree statement = (CommonTree) child;
            int type =
                    switch (statement.getType()) {
                        case LKCParser.CONFIG -> findType(statement);
                        case LKCParser.IF -> findTypeOfFirstSymbol(contentOfIf(statement));
                        default -> Token.INVALID_TOKEN_TYPE;
                    };
            if (type != Token.INVALID_TOKEN_TYPE) {
                return type;
            }
        }
        return Token.INVALID_TOKEN_TYPE;
    }

    /** Returns the prompt of a symbol or choice, or null if there is none. */
    private static String findPrompt(CommonTree ast) {
        String prompt = null;
        for (Object child : ast.getChildren()) {
            CommonTree option = (CommonTree) child;
            boolean canHavePrompt =
                    switch (option.getType()) {
                        case LKCParser.BOOL, LKCParser.BOOLEAN, LKCParser.TRISTATE, LKCParser.PROMPT -> true;
                        default -> false;
                    };
            if (canHavePrompt && readPrompt(option) != null) {
                prompt = readPrompt(option);
            }
        }
        return prompt;
    }

    /**
     * Finds the type of a symbol or choice.
     *
     * @return the token of the last type option, or {@link Token#INVALID_TOKEN_TYPE}
     *         if there is no supported type
     */
    static int findType(CommonTree ast) {
        int type = Token.INVALID_TOKEN_TYPE;
        for (Object child : ast.getChildren()) {
            CommonTree option = (CommonTree) child;
            type = switch (option.getType()) {
                case LKCParser.BOOL,
                        LKCParser.BOOLEAN,
                        LKCParser.TRISTATE,
                        LKCParser.INT,
                        LKCParser.HEX,
                        LKCParser.STRING -> option.getType();
                case LKCParser.DEFAULT ->
                    switch (option.getText()) {
                        case "def_bool" -> LKCParser.BOOL;
                        case "def_tristate" -> LKCParser.TRISTATE;
                        case "def_int" -> LKCParser.INT;
                        case "def_hex" -> LKCParser.HEX;
                        case "def_string" -> LKCParser.STRING;
                        default -> type;
                    };
                default -> type;
            };
        }
        return type;
    }

    /**
     * Reads the prompt of an option, for example of <code>bool "Text"</code> or
     * <code>prompt "Text"</code>.
     *
     * @return the text without quotes and escape characters, or null if there is
     *         none
     */
    private static String readPrompt(CommonTree option) {
        if (option.getChildCount() == 0) {
            return null;
        }
        int type = option.getChild(0).getType();
        if (type != LKCParser.WORD && type != LKCParser.WORD_QUOTE) {
            return null;
        }
        return option.getChild(0).getText().replaceAll("\\\\(.)", "$1");
    }

    /***
     * Process the given dependency option within a config symbol definition.
     *
     * @param cs                The source node of the dependency, i.e. the
     *                          depender.
     * @param option            The subtree containing the dependency option to be
     *                          processed. This should correspond to the name of the
     *                          target node of the dependency, i.e. the dependee.
     * @param reverseDependency If set to true, the dependency is reversed; use this
     *                          to process the `select` option in configuration
     *                          symbols.
     */
    private void processDependency(KconfigNode cs, CommonTree option, boolean reverseDependency) {
        Formula parsedTarget = reverseDependency
                ? KconfigExpressions.readSelect(option, factory)
                : KconfigExpressions.read(option.getChild(0), factory);
        addDependency(cs, parsedTarget, reverseDependency);
    }

    private void addDependency(KconfigNode cs, Formula parsedTarget, boolean reverseDependency) {
        // Check if the target node is already present
        for (Variable nodeVar : parsedTarget.variables()) {
            // A name that is only compared is not a dependency, and its text is used if it is not defined
            if (graph.nodes().get(nodeVar.name()) == null
                    && KconfigComparison.of(nodeVar).isEmpty()
                    && !KconfigExpressions.MODULE.equals(nodeVar.name())) {
                // Target node was not processed yet, create placeholder node with unknown type
                var targetNode = new KconfigUnknownNode(nodeVar.name());
                graph.nodes().put(nodeVar.name(), targetNode);
            }
        }
        if (parsedTarget.type() == FType.TRUE) {
            // "depends on y" restricts nothing
            return;
        }
        if (reverseDependency) {
            // All select statements of a node are kept in one formula
            for (MutablePair<Formula, Boolean> existing : graph.dependencies().get(cs)) {
                if (existing.getRight()) {
                    existing.setLeft(factory.and(existing.getLeft(), parsedTarget));
                    return;
                }
            }
        }
        graph.dependencies().put(cs, MutablePair.of(parsedTarget, reverseDependency));
    }

    /**
     * Returns the node that was created because another node depends on this name
     * before it is defined.
     *
     * @return the placeholder, or null if the name was not used yet
     * @throws IllegalStateException if the name is already defined
     */
    private KconfigUnknownNode findPlaceholder(String nodeName) {
        return switch (graph.nodes().get(nodeName)) {
            case null -> null;
            case KconfigUnknownNode placeholder -> placeholder;
            default ->
                throw new IllegalStateException(
                        nodeName + " is defined more than once. This is only supported for symbols");
        };
    }

    /** The nodes have the order of the file, also if a name was used before its definition. */
    private void define(String name, KconfigNode node) {
        graph.nodes().remove(name);
        graph.nodes().put(name, node);
    }

    private void redirectDependencies(KconfigUnknownNode former, KconfigNode target) {
        // Redirecting of the dependencies themselves is not required, as we use formulas
        graph.nodes().replace(target.getName(), target);
    }
}
