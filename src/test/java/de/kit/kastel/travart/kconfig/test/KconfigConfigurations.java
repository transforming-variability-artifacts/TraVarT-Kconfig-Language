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
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lists all configurations that a user can create for a small Kconfig file. It
 * follows the Kconfig language description and shares no code with the plugin,
 * so it can check the plugin.
 * <p>
 * Supported: bool symbols with prompt, depends on, select and default (also with
 * a condition), menus, if blocks and bool choices. Other options throw an
 * exception. A choice member must not depend on another member of the same
 * choice, because Kconfig then no longer treats it as a member.
 */
final class KconfigConfigurations {

	private static final Pattern PROMPT_OR_TYPE = Pattern
			.compile("(bool|boolean|prompt)(?:\\s+(\"(?:\\\\.|[^\"])*\"))?(?:\\s+if\\s+(.+))?");
	private static final Pattern VALUE = Pattern
			.compile("(select|default|def_bool)\\s+(.+?)(?:\\s+if\\s+(.+))?");
	private static final int MAX_CHOICES = 1 << 16;

	/** A condition is checked against the names of all selected symbols. */
	private record Rule(String value, Predicate<Set<String>> condition) {
	}

	private static final class Entry {
		private final String name;
		private final Entry choice;
		private final List<Predicate<Set<String>>> dependencies = new ArrayList<>();
		private final List<Rule> selects = new ArrayList<>();
		private final List<Rule> defaults = new ArrayList<>();
		private final List<String> members = new ArrayList<>();
		private Predicate<Set<String>> promptCondition;
		private boolean optional;

		private Entry(String name, Entry choice) {
			this.name = name;
			this.choice = choice;
		}

		private boolean dependenciesMet(Set<String> selected) {
			return dependencies.stream().allMatch(d -> d.test(selected));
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

	private void read(String kconfig) {
		Deque<Entry> blocks = new ArrayDeque<>();
		Entry current = null;
		for (String rawLine : kconfig.split("\n")) {
			String line = rawLine.strip();
			String[] words = line.split("\\s+", 2);
			String rest = words.length > 1 ? words[1] : "";
			switch (words[0]) {
			case "" -> {
			}
			case "config" -> {
				Entry choice = blocks.stream().filter(choices::contains).findFirst().orElse(null);
				current = new Entry(rest, choice);
				blocks.forEach(inherit(current));
				symbols.put(rest, current);
				if (choice != null) {
					choice.members.add(rest);
				}
			}
			case "choice", "menu", "if" -> {
				current = new Entry(rest, null);
				blocks.forEach(inherit(current));
				if (words[0].equals("choice")) {
					choices.add(current);
				} else if (words[0].equals("if")) {
					current.dependencies.add(KconfigExpression.parse(rest));
				}
				blocks.push(current);
			}
			case "endchoice", "endmenu", "endif" -> blocks.pop();
			case "depends" -> current.dependencies.add(KconfigExpression.parse(rest.replaceFirst("on\\s+", "")));
			case "optional" -> current.optional = true;
			default -> readOption(current, line);
			}
		}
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
				.filter(s -> s.choice == null && s.promptCondition != null).toList();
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

	private boolean isSelected(Entry symbol, Set<String> wanted, Set<String> selected) {
		for (Entry other : symbols.values()) {
			for (Rule select : other.selects) {
				if (select.value().equals(symbol.name) && selected.contains(other.name)
						&& select.condition().test(selected)) {
					return true;
				}
			}
		}
		if (symbol.isVisible(selected)) {
			return wanted.contains(symbol.name);
		}
		return symbol.dependenciesMet(selected) && symbol.defaults.stream()
				.filter(d -> d.condition().test(selected)).findFirst()
				.map(d -> KconfigExpression.parse(d.value()).test(selected)).orElse(false);
	}

	private void addChoice(Entry choice, Set<String> wanted, Set<String> selected, Set<String> next) {
		if (!choice.isVisible(selected)) {
			return;
		}
		List<String> visible = choice.members.stream().filter(m -> symbols.get(m).isVisible(selected)).toList();
		visible.stream().filter(wanted::contains).findFirst()
				.or(() -> choice.optional ? Optional.empty() : visible.stream().findFirst())
				.ifPresent(next::add);
	}
}
