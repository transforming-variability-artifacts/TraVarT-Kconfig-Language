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
package de.kit.kastel.travart.kconfig.io;

import at.jku.cps.travart.core.common.Format;
import at.jku.cps.travart.core.common.ISerializer;
import at.jku.cps.travart.core.exception.NotSupportedVariabilityTypeException;
import de.kit.kastel.travart.kconfig.model.KconfigGraph;
import de.kit.kastel.travart.kconfig.model.KconfigMetadata;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.model.KconfigUnknownNode;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigBooleanChoice;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigChoice;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigTristateChoice;
import de.kit.kastel.travart.kconfig.model.nodes.menu.KconfigMenuNode;
import de.kit.kastel.travart.kconfig.model.nodes.menu.KconfigMenuconfigNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigBooleanNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigHexNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigIntNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigStringNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigTristateNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigValueNode;
import de.kit.kastel.travart.kconfig.parser.KconfigExpressions;
import de.kit.kastel.travart.kconfig.parser.TreeProcessor;
import de.kit.kastel.travart.kconfig.transformation.KconfigIfBlocks;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.apache.commons.lang3.tuple.MutablePair;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.logicng.formulas.Formula;

/** Writes Kconfig files. */
public class KconfigModelSerializer implements ISerializer<KconfigModel> {

    private static final Logger LOGGER = LogManager.getLogger();

    /** Writes a node and everything inside it. */
    private void serialize(final KconfigModel km, StringBuilder writer, KconfigNode node, int tabulation)
            throws NotSupportedVariabilityTypeException {
        for (KconfigMetadata metadata : node.getMetadata()) {
            writer.append("\t".repeat(tabulation) + KconfigMetadata.PREFIX + metadata + "\n");
        }
        if (node instanceof KconfigMenuNode menuNode) {
            switch (node) {
                // Without a default, Kconfig selects the first symbol of a choice. So their order is not changed
                case KconfigBooleanChoice bc:
                    writer.append("\t".repeat(tabulation) + writeName(bc) + "\n");
                    writer.append("\t".repeat(tabulation + 1) + typeWithPrompt(typeOf(bc, "bool"), node) + "\n");
                    writeDefaults(node, writer, tabulation + 1);
                    writeOptional(bc, writer, tabulation + 1);
                    processDependencies(km, bc, writer, tabulation + 1);
                    writeAll(km, writer, List.copyOf(bc.getContents()), 0, tabulation + 1);
                    writer.append("\t".repeat(tabulation) + "endchoice\n\n");
                    break;
                case KconfigTristateChoice tc:
                    writer.append("\t".repeat(tabulation) + writeName(tc) + "\n");
                    writer.append("\t".repeat(tabulation + 1) + typeWithPrompt(typeOf(tc, "tristate"), node) + "\n");
                    writeDefaults(node, writer, tabulation + 1);
                    writeOptional(tc, writer, tabulation + 1);
                    processDependencies(km, tc, writer, tabulation + 1);
                    writeAll(km, writer, List.copyOf(tc.getContents()), 0, tabulation + 1);
                    writer.append("\t".repeat(tabulation) + "endchoice\n\n");
                    break;
                case KconfigMenuconfigNode mc:
                    writer.append("menuconfig " + node.getName() + "\n");
                    break;
                default:
                    LOGGER.debug("Matched default case for KconfigMenuNode, hoping for actual menu block...");
                    writer.append("\t".repeat(tabulation) + "menu "
                            + quote(Objects.requireNonNullElse(node.getPrompt(), node.getName())) + "\n");
                    for (String condition : menuNode.getVisibleIf()) {
                        writer.append("\t".repeat(tabulation + 1) + "visible if " + condition + "\n");
                    }
                    processDependencies(km, menuNode, writer, tabulation + 1);
                    writeAll(km, writer, getDefinitionOrder(menuNode.getSubgraph(km)), 0, tabulation + 1);
                    writer.append("\t".repeat(tabulation) + "endmenu\n\n");
            }
        } else if (node instanceof KconfigValueNode) {
            // TODO Ensure that the order in which config symbols occur is valid
            writer.append("\t".repeat(tabulation) + "config " + node.getName() + "\n");
            switch (node) {
                case KconfigBooleanNode b:
                    writer.append("\t".repeat(tabulation + 1) + typeWithPrompt("bool", node) + "\n");
                    if (b.getModulesOption() != null) {
                        writer.append("\t".repeat(tabulation + 1) + b.getModulesOption() + "\n");
                    }
                    writeDefaults(node, writer, tabulation + 1);
                    processDependencies(km, b, writer, tabulation + 1);
                    break;
                case KconfigIntNode i:
                    writer.append("\t".repeat(tabulation + 1)
                            + typeWithPrompt(node instanceof KconfigHexNode ? "hex" : "int", node) + "\n");
                    for (String range : i.getRanges()) {
                        writer.append("\t".repeat(tabulation + 1) + "range " + range + "\n");
                    }
                    writeDefaults(node, writer, tabulation + 1);
                    processDependencies(km, i, writer, tabulation + 1);
                    break;
                case KconfigTristateNode t:
                    writer.append("\t".repeat(tabulation + 1) + typeWithPrompt("tristate", node) + "\n");
                    writeDefaults(node, writer, tabulation + 1);
                    processDependencies(km, t, writer, tabulation + 1);
                    break;
                case KconfigStringNode s:
                    writer.append("\t".repeat(tabulation + 1) + typeWithPrompt("string", node) + "\n");
                    writeDefaults(node, writer, tabulation + 1);
                    processDependencies(km, s, writer, tabulation + 1);
                    break;
                default:
                    throw new IllegalStateException("Cannot write invalid Kconfig model!");
            }
        }
        writer.append('\n');
    }

    private void processDependencies(final KconfigModel km, KconfigNode node, StringBuilder writer, int tabulation) {
        for (String implied : node.getImplied()) {
            writer.append("\t".repeat(tabulation) + "imply " + implied + "\n");
        }
        if (km.getDependencies().keySet().contains(node)) {
            List<MutablePair<Formula, Boolean>> all =
                    km.getInnerGraph().dependencies().get(node);
            for (MutablePair<Formula, Boolean> dep :
                    KconfigIfBlocks.otherDependencies(node, all).orElse(all)) {
                if (dep.right) {
                    for (String select : KconfigExpressions.writeSelects(dep.left)) {
                        writer.append("\t".repeat(tabulation) + select + "\n");
                    }
                } else {
                    writer.append("\t".repeat(tabulation) + "depends on " + KconfigExpressions.write(dep.left) + "\n");
                }
            }
            writer.append("\n");
        }
    }

    /**
     * Writes several nodes, and the <code>if</code> blocks around them. All nodes of
     * a block are written together. The order of the definitions has no meaning in
     * Kconfig.
     *
     * @param depth the number of blocks that are already open
     */
    private void writeAll(KconfigModel km, StringBuilder writer, List<KconfigNode> nodes, int depth, int tabulation)
            throws NotSupportedVariabilityTypeException {
        Map<String, List<KconfigNode>> blocks = new HashMap<>();
        for (KconfigNode node : nodes) {
            findIfBlock(km, node, depth)
                    .ifPresent(b ->
                            blocks.computeIfAbsent(b, x -> new ArrayList<>()).add(node));
        }
        for (KconfigNode node : nodes) {
            if (node instanceof KconfigUnknownNode) {
                continue; // It was not defined in the original file either
            }
            Optional<String> block = findIfBlock(km, node, depth);
            if (block.isEmpty()) {
                serialize(km, writer, node, tabulation);
                continue;
            }
            List<KconfigNode> content = blocks.remove(block.get());
            if (content != null) {
                writer.append("\t".repeat(tabulation))
                        .append("if ")
                        .append(block.get())
                        .append("\n\n");
                writeAll(km, writer, content, depth + 1, tabulation + 1);
                writer.append("\t".repeat(tabulation)).append("endif\n\n");
            }
        }
    }

    private static Optional<String> findIfBlock(KconfigModel km, KconfigNode node, int depth) {
        boolean isInBlock = node.getIfBlocks().size() > depth
                && KconfigIfBlocks.otherDependencies(
                                node, km.getInnerGraph().dependencies().get(node))
                        .isPresent();
        return isInBlock ? Optional.of(node.getIfBlocks().get(depth)) : Optional.empty();
    }

    private static void writeDefaults(KconfigNode node, StringBuilder writer, int tabulation) {
        for (String value : node.getDefaults()) {
            writer.append("\t".repeat(tabulation) + "default " + value + "\n");
        }
    }

    private static void writeOptional(KconfigChoice choice, StringBuilder writer, int tabulation) {
        if (choice.isOptional()) {
            writer.append("\t".repeat(tabulation) + "optional\n");
        }
    }

    private static String writeName(KconfigChoice choice) {
        return choice.isNamed() ? "choice " + choice.getName() : "choice";
    }

    /**
     * Without an own type, a choice has the type of its first symbol. Linux only
     * allows this form.
     */
    private static String typeOf(KconfigChoice choice, String type) {
        boolean isClear = choice.getContents().stream()
                .allMatch(s -> (choice instanceof KconfigTristateChoice) == (s instanceof KconfigTristateNode));
        return !choice.isNamed() && choice.getPrompt() != null && isClear ? "prompt" : type;
    }

    /**
     * Without a prompt, the user cannot see or change a symbol in Kconfig.
     */
    private static String typeWithPrompt(String type, KconfigNode node) {
        if (node.getPrompt() == null) {
            return type;
        }
        String condition = node.getPromptCondition() == null ? "" : " if " + node.getPromptCondition();
        return type + " " + quote(node.getPrompt()) + condition;
    }

    private static String quote(String text) {
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private List<KconfigNode> getDefinitionOrderWithoutChildren(KconfigGraph graph) {
        LOGGER.info("Called getDefinitionOrderWithoutChildren (will ignore children!)");
        List<KconfigNode> order = new ArrayList<KconfigNode>();
        // Start with random node
        for (KconfigNode node : graph.nodes().values()) {
            LOGGER.debug("Currently " + order.size() + " node(s) in order!");
            // If already processed, skip
            if (order.contains(node)) {
                continue;
            }
            // Ignore children nodes, these are aggregated when the parent node is being processed
            if (node.getEnclosingNode() != null) {
                continue;
            }
            if (order.size() > graph.nodes().size()) {
                throw new IllegalStateException(
                        "Order contains more nodes than there are nodes in the KconfigGraph instance! Stuck in loop?");
            }
            order = calculateDefinitionOrder(graph, node, order, new ArrayList<KconfigNode>());
        }
        return order;
    }

    private List<KconfigNode> getDefinitionOrder(KconfigGraph graph) {
        LOGGER.info("Called getDefinitionOrder (will not ignore children!)");
        List<KconfigNode> order = new ArrayList<KconfigNode>();
        // Start with random node
        for (KconfigNode node : graph.nodes().values()) {
            // If already processed, skip
            if (order.contains(node)) {
                continue;
            }
            // Ignore children nodes, these are aggregated when the parent node is being processed
            order = calculateDefinitionOrder(graph, node, order, new ArrayList<KconfigNode>());
        }
        return order;
    }

    private List<KconfigNode> calculateDefinitionOrder(
            KconfigGraph graph, KconfigNode current, List<KconfigNode> order, Collection<KconfigNode> visited) {
        if (current.getEnclosingNode() != null) {
            LOGGER.debug("Current node (" + current.getName() + ") has enclosing node, is this expected?");
        }
        // Are there any nodes that these nodes depend on that we need to process?
        Stream<MutablePair<Formula, Boolean>> containedDependencies = Stream.empty();
        if (current instanceof KconfigMenuNode menu) {
            containedDependencies = menu.getContents().stream().flatMap(e -> graph.dependencies().get(e).stream());
            LOGGER.debug("Node has children, also considering children's dependencies!");
        }
        List<KconfigNode> dependees = Stream.concat(graph.dependencies().get(current).stream(), containedDependencies)
                .flatMap(e -> TreeProcessor.extractNodes(e.left, graph).stream())
                .collect(Collectors.toList());
        dependees.replaceAll(e -> {
            KconfigNode replacement = e;
            while (replacement.getEnclosingNode() != null
                    && graph.nodes().containsValue(replacement.getEnclosingNode())) {
                LOGGER.debug("Replacing " + replacement.getName() + " with enclosing "
                        + replacement.getEnclosingNode().getName() + "!");
                replacement = replacement.getEnclosingNode();
            }
            return replacement;
        });
        visited.add(current);
        dependees = dependees.stream().distinct().toList(); // Cull duplicates!
        for (KconfigNode dependee : dependees) {
            if (order.contains(dependee) || visited.contains(dependee)) {
                // Menus and choices can depend on each other through their content. The order is only
                // for the reader of the file, so it does not have to be perfect
                continue;
            }
            // FIXME Do we need to clone `order` every time we recurse?
            LOGGER.debug("Recursing deeper to " + dependee.getName() + ", already visited: " + visited);
            order = calculateDefinitionOrder(graph, dependee, order, visited);
            LOGGER.debug("Updated/calculated new suborder: " + order);
        }
        // After dependees and containing nodes are processed, add current node
        order.add(current);
        // Return final order
        return order;
    }

    @Override
    public Format getFormat() {
        return KconfigFormat.getInstance();
    }

    @Override
    public String serialize(KconfigModel model) throws NotSupportedVariabilityTypeException {
        KconfigLoops.check(model.getInnerGraph());
        StringBuilder builder = new StringBuilder();
        if (model.getMainMenu() != null) {
            builder.append("mainmenu ").append(quote(model.getMainMenu())).append("\n\n");
        }
        writeAll(model, builder, getDefinitionOrderWithoutChildren(model.getInnerGraph()), 0, 0);
        return builder.toString();
    }
}
