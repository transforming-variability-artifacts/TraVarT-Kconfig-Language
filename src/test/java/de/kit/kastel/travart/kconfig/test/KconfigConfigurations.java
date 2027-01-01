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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

/**
 * Lists all configurations that a user can create for a small Kconfig file. It
 * follows the Kconfig language description and shares no code with the plugin,
 * so it can check the plugin.
 * <p>
 * Supported: bool symbols with prompt, depends on, select and default (also with
 * a condition), menus, if blocks and bool choices. Other options throw an
 * exception.
 */
final class KconfigConfigurations {

    private static final Pattern PROMPT_OR_TYPE =
            Pattern.compile("(bool|boolean|prompt)(?:\\s+(\"(?:\\\\.|[^\"])*\"))?(?:\\s+if\\s+(.+))?");
    private static final Pattern VALUE = Pattern.compile("(select|default|def_bool)\\s+(.+?)(?:\\s+if\\s+(.+))?");
    private static final int MAX_CHOICES = 1 << 16;

    /** A condition is checked against the names of all selected symbols. */
    private record Rule(String value, Predicate<Set<String>> condition) {}

    private static final class Entry {
        private final String name;
        private Entry choice;
        private final List<Predicate<Set<String>>> dependencies = new ArrayList<>();
        private final List<Rule> selects = new ArrayList<>();
        private final List<Rule> defaults = new ArrayList<>();
        private final List<String> members = new ArrayList<>();
        private final List<String> dependencyTexts = new ArrayList<>();
        private Predicate<Set<String>> promptCondition;
        private boolean optional;

        private Entry(String name, Entry choice) {
            this.name = name;
            this.choice = choice;
        }

        private boolean dependenciesMet(Set<String> selected) {
            return dependencies.stream().allMatch(d -> d.test(selected));
        }

        /** Checks whether one part of a condition such as <code>A &amp;&amp; !B</code> is the symbol. */
        private boolean needs(String symbol) {
            return dependencyTexts.stream()
                    .filter(t -> !t.contains("("))
                    .filter(t -> !t.contains("||"))
                    .flatMap(t -> Arrays.stream(t.split("&&")))
                    .map(String::strip)
                    .anyMatch(symbol::equals);
        }

        private boolean isVisible(Set<String> selected) {
            return promptCondition != null && promptCondition.test(selected) && dependenciesMet(selected);
        }
    }

    private final Map<String, Entry> symbols = new LinkedHashMap<>();
    private final List<Entry> choices = new ArrayList<>();

    private KconfigConfigurations(String kconfig) {
        read(kconfig);
    }

    static Set<Set<String>> of(String kconfig) {
        return new KconfigConfigurations(kconfig).enumerate();
    }

    /**
     * Creates some random configurations, also for files that are too large to list
     * all of them.
     */
    static List<Set<String>> random(String kconfig, int number, Random random) {
        KconfigConfigurations model = new KconfigConfigurations(kconfig);
        return IntStream.range(0, number)
                .mapToObj(i -> {
                    // From few to many selected symbols
                    double probability = (i + 1.0) / number;
                    Set<String> wanted = new TreeSet<>();
                    // Sorted, so that the result does not depend on the order in the file
                    model.symbols.keySet().stream()
                            .sorted()
                            .filter(s -> model.symbols.get(s).choice == null)
                            .filter(s -> random.nextDouble() < probability)
                            .forEach(wanted::add);
                    for (Entry choice : model.choices) {
                        wanted.add(choice.members.get(random.nextInt(choice.members.size())));
                    }
                    return model.evaluate(wanted);
                })
                .toList();
    }

    private void read(String kconfig) {
        Deque<Entry> blocks = new ArrayDeque<>();
        Entry current = null;
        for (String rawLine : kconfig.split("\n")) {
            String line = rawLine.strip();
            String[] words = line.split("\\s+", 2);
            String rest = words.length > 1 ? words[1] : "";
            switch (words[0]) {
                case "", "#" -> {
                    // Kconfig ignores comments
                }
                case "config" -> {
                    Entry choice = blocks.stream()
                            .filter(choices::contains)
                            .findFirst()
                            .orElse(null);
                    current = new Entry(rest, choice);
                    blocks.forEach(inherit(current));
                    symbols.put(rest, current);
                    if (choice != null) {
                        choice.members.add(rest);
                        // The if blocks inside the choice
                        blocks.stream()
                                .takeWhile(b -> b != choice)
                                .map(b -> b.dependencyTexts)
                                .forEach(current.dependencyTexts::addAll);
                    }
                }
                case "endchoice" -> removeSubmenus(blocks.pop());
                case "choice", "menu", "if" -> {
                    current = new Entry(rest, null);
                    blocks.forEach(inherit(current));
                    if (words[0].equals("choice")) {
                        choices.add(current);
                    } else if (words[0].equals("if")) {
                        current.dependencies.add(KconfigExpression.parse(rest));
                        current.dependencyTexts.add(rest);
                    }
                    blocks.push(current);
                }
                case "endmenu", "endif" -> blocks.pop();
                case "depends" -> {
                    String condition = rest.replaceFirst("on\\s+", "");
                    current.dependencies.add(KconfigExpression.parse(condition));
                    current.dependencyTexts.add(condition);
                }
                case "optional" -> current.optional = true;
                default -> readOption(current, line);
            }
        }
    }

    /**
     * Kconfig places a symbol below the one before it, if it depends on that one. In
     * a choice, only the symbols on the first level belong to the choice.
     */
    private void removeSubmenus(Entry choice) {
        List<String> members = List.copyOf(choice.members);
        int next = 0;
        while (next < members.size()) {
            int end = endOfSubmenu(members, next);
            for (String symbol : members.subList(next + 1, end)) {
                symbols.get(symbol).choice = null;
                choice.members.remove(symbol);
            }
            next = end;
        }
    }

    private int endOfSubmenu(List<String> names, int start) {
        int next = start + 1;
        while (next < names.size() && symbols.get(names.get(next)).needs(names.get(start))) {
            next = endOfSubmenu(names, next);
        }
        return next;
    }

    /** The conditions of a block also apply to everything inside it. */
    private static Consumer<Entry> inherit(Entry entry) {
        return block -> entry.dependencies.add(block::dependenciesMet);
    }

    private static void readOption(Entry entry, String line) {
        Matcher type = PROMPT_OR_TYPE.matcher(line);
        if (type.matches()) {
            if (type.group(2) != null) {
                entry.promptCondition = condition(type.group(3));
                if (type.group(3) != null) {
                    entry.dependencyTexts.add(type.group(3));
                }
            }
            return;
        }
        Matcher value = VALUE.matcher(line);
        if (!value.matches()) {
            throw new IllegalArgumentException("Not supported by this test: " + line);
        }
        List<Rule> rules = value.group(1).equals("select") ? entry.selects : entry.defaults;
        rules.add(new Rule(value.group(2), condition(value.group(3))));
    }

    private static Predicate<Set<String>> condition(String expression) {
        return expression == null ? selected -> true : KconfigExpression.parse(expression);
    }

    private Set<Set<String>> enumerate() {
        List<Entry> chosenByUser = symbols.values().stream()
                .filter(s -> s.choice == null && s.promptCondition != null)
                .toList();
        long inputs = 1L << chosenByUser.size();
        for (Entry choice : choices) {
            inputs *= choice.members.size() + 1L;
        }
        if (inputs > MAX_CHOICES) {
            throw new IllegalArgumentException("Model is too large for this test");
        }
        Set<Set<String>> result = new HashSet<>();
        for (long input = 0; input < inputs; input++) {
            long rest = input;
            Set<String> wanted = new TreeSet<>();
            for (Entry symbol : chosenByUser) {
                if (rest % 2 == 1) {
                    wanted.add(symbol.name);
                }
                rest /= 2;
            }
            for (Entry choice : choices) {
                int options = choice.members.size() + 1;
                int index = (int) (rest % options);
                if (index > 0) {
                    wanted.add(choice.members.get(index - 1));
                }
                rest /= options;
            }
            result.add(evaluate(wanted));
        }
        return result;
    }

    /** Applies the rules until nothing changes, as Kconfig does. */
    private Set<String> evaluate(Set<String> wanted) {
        Set<String> selected = Set.of();
        for (int round = 0; round <= 2 * symbols.size() + 2; round++) {
            Set<String> next = new TreeSet<>();
            for (Entry symbol : symbols.values()) {
                if (symbol.choice == null && isSelected(symbol, wanted, selected)) {
                    next.add(symbol.name);
                }
            }
            for (Entry choice : choices) {
                addChoice(choice, wanted, selected, next);
            }
            if (next.equals(selected)) {
                return next;
            }
            selected = next;
        }
        throw new IllegalArgumentException("Dependency loop in the test model");
    }

    /** A <code>select</code> has no effect if the <code>depends on</code> lines of its own symbol are not met. */
    private boolean isSelected(Entry symbol, Set<String> wanted, Set<String> selected) {
        for (Entry other : symbols.values()) {
            for (Rule select : other.selects) {
                if (select.value().equals(symbol.name)
                        && selected.contains(other.name)
                        && other.dependenciesMet(selected)
                        && select.condition().test(selected)) {
                    return true;
                }
            }
        }
        if (symbol.isVisible(selected)) {
            return wanted.contains(symbol.name);
        }
        return symbol.dependenciesMet(selected)
                && symbol.defaults.stream()
                        .filter(d -> d.condition().test(selected))
                        .findFirst()
                        .map(d -> KconfigExpression.parse(d.value()).test(selected))
                        .orElse(false);
    }

    private void addChoice(Entry choice, Set<String> wanted, Set<String> selected, Set<String> next) {
        if (!choice.isVisible(selected)) {
            return;
        }
        List<String> visible = choice.members.stream()
                .filter(m -> symbols.get(m).isVisible(selected))
                .toList();
        visible.stream()
                .filter(wanted::contains)
                .findFirst()
                .or(() -> choice.optional ? Optional.empty() : visible.stream().findFirst())
                .ifPresent(next::add);
    }
}
