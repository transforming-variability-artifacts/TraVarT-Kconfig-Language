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

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.logicng.formulas.FType;
import org.logicng.formulas.Formula;
import org.logicng.formulas.FormulaFactory;

import at.jku.cps.travart.core.helpers.TraVarTUtils;
import de.kit.kastel.travart.kconfig.model.KconfigGraph;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.model.nodes.menu.KconfigMenuNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigHexNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigIntNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigStringNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigValueNode;
import de.kit.kastel.travart.kconfig.parser.KconfigExpressions;
import de.kit.kastel.travart.kconfig.parser.KconfigExpressions.Range;
import de.kit.kastel.travart.kconfig.parser.KconfigExpressions.Value;
import de.vill.model.Feature;
import de.vill.model.FeatureModel;
import de.vill.model.FeatureType;
import de.vill.model.building.VariableReference;
import de.vill.model.constraint.AndConstraint;
import de.vill.model.constraint.Constraint;
import de.vill.model.constraint.EqualEquationConstraint;
import de.vill.model.constraint.ExpressionConstraint;
import de.vill.model.constraint.GreaterEqualsEquationConstraint;
import de.vill.model.constraint.ImplicationConstraint;
import de.vill.model.constraint.LowerEqualsEquationConstraint;
import de.vill.model.expression.Expression;
import de.vill.model.expression.LiteralExpression;
import de.vill.model.expression.NumberExpression;
import de.vill.model.expression.StringExpression;

/**
 * Symbols with the type <code>int</code>, <code>hex</code> or
 * <code>string</code> become Integer and String features. In Kconfig, they
 * cannot be switched off: they have a value exactly if their conditions are met.
 * <ul>
 * <li>A <code>range</code> becomes a constraint and is stored in the attribute
 * <code>range</code>.</li>
 * <li>When the user does not see the symbol, its default decides the value. This
 * is a constraint too.</li>
 * <li>UVL has no hexadecimal numbers. The attribute <code>hex</code> stores that
 * the way back has to write them.</li>
 * </ul>
 */
public final class KconfigNumbersAndTexts {

	public static final String RANGE_ATTRIBUTE = "range";
	public static final String HEX_ATTRIBUTE = "hex";

	private static final Logger LOGGER = LogManager.getLogger();

	private static final int HEX_BASE = 16;
	private static final String HEX_PREFIX = "0[xX]";

	private KconfigNumbersAndTexts() {
	}

	public static void addToFeature(final KconfigNode node, final Feature feature) {
		if (node instanceof KconfigStringNode) {
			feature.setFeatureType(FeatureType.STRING);
		} else if (node instanceof KconfigIntNode number) {
			feature.setFeatureType(FeatureType.INT);
			if (node instanceof KconfigHexNode) {
				TraVarTUtils.addAttribute(feature, HEX_ATTRIBUTE, true);
			}
			if (!number.getRanges().isEmpty()) {
				TraVarTUtils.addAttribute(feature, RANGE_ATTRIBUTE,
						KconfigPrompts.toUvlText(String.join(KconfigDefaults.SEPARATOR, number.getRanges())));
			}
		}
	}

	/** The way back: creates the symbol, or nothing if the feature has no number or text. */
	public static Optional<KconfigNode> createNode(final Feature feature, final KconfigMenuNode enclosing) {
		String name = feature.getFeatureName();
		if (feature.getFeatureType() == FeatureType.STRING) {
			return Optional.of(new KconfigStringNode(name, enclosing));
		}
		if (feature.getFeatureType() != FeatureType.INT) {
			return Optional.empty();
		}
		boolean isHex = Boolean.TRUE.equals(TraVarTUtils.getAttributeValue(feature, HEX_ATTRIBUTE));
		KconfigIntNode number = isHex ? new KconfigHexNode(name, enclosing) : new KconfigIntNode(name, enclosing);
		if (TraVarTUtils.getAttributeValue(feature, RANGE_ATTRIBUTE) instanceof String text) {
			number.setRanges(KconfigDefaults.split(text));
		}
		return Optional.of(number);
	}

	/**
	 * Returns when the user or a default gives a value to the symbol, without the
	 * <code>depends on</code> lines.
	 */
	public static Formula hasValue(final KconfigNode node, final KconfigGraph graph, final FormulaFactory f) {
		return f.or(visible(node, graph, f), f.or(readDefaults(node, graph, f).stream().map(Value::condition).toList()));
	}

	private static List<Value> readDefaults(KconfigNode node, KconfigGraph graph, FormulaFactory f) {
		return KconfigExpressions.readValues(node.getDefaults(), f).stream().map(v -> new Value(v.text(), v.isQuoted(),
				KconfigPromptConditions.withoutUndefined(v.condition(), graph, f))).toList();
	}

	private static List<Range> readRanges(KconfigIntNode number, KconfigGraph graph, FormulaFactory f) {
		return KconfigExpressions.readRanges(number.getRanges(), f).stream().map(r -> new Range(r.lower(), r.upper(),
				KconfigPromptConditions.withoutUndefined(r.condition(), graph, f))).toList();
	}

	private static Formula visible(KconfigNode node, KconfigGraph graph, FormulaFactory f) {
		return node.getPrompt() == null ? f.falsum() : KconfigPromptConditions.read(node, graph, f);
	}

	/** Adds the constraints for the value of a symbol. */
	public static void addConstraints(final FeatureModel fm, final KconfigNode node, final KconfigGraph graph,
			final FormulaFactory f) {
		List<Range> ranges = node instanceof KconfigIntNode number ? readRanges(number, graph, f) : List.of();
		Formula isThere = f.variable(node.getName());
		Formula noneBefore = isThere;
		for (Range range : ranges) {
			Optional<Expression> lower = expression(range.lower(), false, node, graph);
			Optional<Expression> upper = expression(range.upper(), false, node, graph);
			if (lower.isPresent() && upper.isPresent()) {
				add(fm, f.and(noneBefore, range.condition()), new AndConstraint(
						new GreaterEqualsEquationConstraint(reference(node), lower.get()),
						new LowerEqualsEquationConstraint(reference(node), upper.get())));
			}
			noneBefore = f.and(noneBefore, f.not(range.condition()));
		}
		noneBefore = f.and(isThere, visible(node, graph, f).negate());
		for (Value value : readDefaults(node, graph, f)) {
			addDefault(fm, node, value, f.and(noneBefore, value.condition()), ranges, graph);
			noneBefore = f.and(noneBefore, f.not(value.condition()));
		}
	}

	/** A default outside of the range is changed to the nearest limit. */
	private static void addDefault(FeatureModel fm, KconfigNode node, Value value, Formula condition,
			List<Range> ranges, KconfigGraph graph) {
		FormulaFactory f = condition.factory();
		Formula noneBefore = condition;
		for (Range range : ranges) {
			Optional<Integer> number = number(value.text(), node);
			Optional<Integer> lower = number(range.lower(), node);
			Optional<Integer> upper = number(range.upper(), node);
			if (number.isPresent() && lower.isPresent() && upper.isPresent()) {
				int inRange = Math.max(lower.get(), Math.min(upper.get(), number.get()));
				add(fm, f.and(noneBefore, range.condition()),
						new EqualEquationConstraint(reference(node), new NumberExpression(inRange)));
			}
			noneBefore = f.and(noneBefore, f.not(range.condition()));
		}
		Formula noRange = noneBefore;
		expression(value.text(), value.isQuoted(), node, graph)
				.ifPresent(e -> add(fm, noRange, new EqualEquationConstraint(reference(node), e)));
	}

	private static void add(FeatureModel fm, Formula condition, Constraint value) {
		// Another number or text can only be used when it is there
		FormulaFactory f = condition.factory();
		Formula when = f.and(condition,
				f.and(value.getReferences().stream().map(r -> f.variable(r.getIdentifier())).distinct().toList()));
		if (when.type() != FType.FALSE) {
			TraVarTUtils.addOwnConstraint(fm, new ImplicationConstraint(TraVarTUtils.buildConstraintFromFormula(when), value));
		}
	}

	/** Returns the value for UVL: a number, a text or another symbol. */
	private static Optional<Expression> expression(String text, boolean isQuoted, KconfigNode node, KconfigGraph graph) {
		if (!isQuoted && KconfigValueNode.isNumberOrText(graph.nodes().get(text))) {
			return Optional.of(reference(graph.nodes().get(text)));
		}
		if (node instanceof KconfigStringNode) {
			return Optional.of(new StringExpression(KconfigPrompts.toUvlText(text)));
		}
		Optional<Integer> number = number(text, node);
		if (number.isEmpty()) {
			LOGGER.warn("The value {} of {} is not a number that UVL can read, there is no constraint for it", text,
					node.getName());
		}
		return number.map(NumberExpression::new);
	}

	/** The UVL library can only read numbers with 32 bits. */
	private static Optional<Integer> number(String text, KconfigNode node) {
		boolean isHex = node instanceof KconfigHexNode || text.matches(HEX_PREFIX + ".*");
		try {
			return Optional.of(isHex ? Integer.valueOf(text.replaceFirst(HEX_PREFIX, ""), HEX_BASE) : Integer.valueOf(text));
		} catch (NumberFormatException e) {
			return Optional.empty();
		}
	}

	private static LiteralExpression reference(KconfigNode node) {
		return new LiteralExpression((VariableReference) TraVarTUtils.createLiteral(node.getName()).getReference());
	}

	/** Returns the constraints that only contain features. The others are about a number or text. */
	public static List<Constraint> withoutComparisons(final FeatureModel fm) {
		return new ArrayList<>(
				TraVarTUtils.getOwnConstraints(fm).stream().filter(c -> !containsComparison(c)).toList());
	}

	private static boolean containsComparison(Constraint constraint) {
		return constraint instanceof ExpressionConstraint
				|| constraint.getConstraintSubParts().stream().anyMatch(KconfigNumbersAndTexts::containsComparison);
	}
}
