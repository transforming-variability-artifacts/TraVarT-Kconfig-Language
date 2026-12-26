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

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

import org.antlr.runtime.tree.CommonTree;
import org.antlr.runtime.tree.Tree;
import org.logicng.formulas.FType;
import org.logicng.formulas.Formula;
import org.logicng.formulas.FormulaFactory;
import org.logicng.formulas.Literal;
import org.logicng.formulas.Not;

/**
 * Converts between Kconfig conditions such as <code>A &amp;&amp; !B</code> and
 * formulas.
 */
public final class KconfigExpressions {

	private static final String YES = "y";
	private static final String NO = "n";

	private KconfigExpressions() {
	}

	/**
	 * Builds the formula for a condition in the syntax tree. Of the comparisons,
	 * only <code>A=n</code> and <code>A!=n</code> are supported: the formula knows
	 * whether a symbol is selected, but not its value.
	 */
	static Formula read(final Tree condition, final FormulaFactory factory) {
		return switch (condition.getType()) {
		case LKCParser.OR -> factory.or(read(condition.getChild(0), factory), read(condition.getChild(1), factory));
		case LKCParser.AND -> factory.and(read(condition.getChild(0), factory), read(condition.getChild(1), factory));
		case LKCParser.NOT -> factory.not(read(condition.getChild(0), factory));
		case LKCParser.EQUAL, LKCParser.UNEQUAL -> readComparison(condition, factory);
		default -> switch (condition.getText()) {
			case YES -> factory.verum();
			case NO -> factory.falsum();
			default -> factory.variable(condition.getText());
			};
		};
	}

	private static Formula readComparison(final Tree comparison, final FormulaFactory factory) {
		if (!NO.equals(comparison.getChild(1).getText())) {
			throw new IllegalStateException("Comparison is not supported in line " + comparison.getLine() + ": "
					+ comparison.getChild(0).getText() + comparison.getText() + comparison.getChild(1).getText());
		}
		Formula symbol = read(comparison.getChild(0), factory);
		return comparison.getType() == LKCParser.EQUAL ? factory.not(symbol) : symbol;
	}

	/**
	 * Builds the formula that has to be true if an element with this select
	 * statement is selected: <code>select A if B</code> means "A or not B".
	 */
	static Formula readSelect(final CommonTree select, final FormulaFactory factory) {
		Formula target = factory.variable(select.getChild(0).getText());
		if (select.getChildCount() == 1) {
			return target;
		}
		Formula condition = read(select.getChild(1).getChild(0), factory);
		return factory.or(factory.not(condition).nnf(), target);
	}

	/** Writes a formula as a Kconfig condition. */
	public static String write(final Formula formula) {
		return switch (formula.type()) {
		case TRUE -> YES;
		case FALSE -> NO;
		case LITERAL -> (((Literal) formula).phase() ? "" : "!") + ((Literal) formula).name();
		case AND -> join(formula, " && ");
		case OR -> join(formula, " || ");
		case NOT -> "!(" + write(((Not) formula).operand()) + ")";
		// Kconfig has no operator for these
		case IMPL, EQUIV -> write(formula.nnf());
		default -> throw new IllegalArgumentException("Kconfig cannot express " + formula);
		};
	}

	private static String join(final Formula formula, final String operator) {
		return parts(formula).stream()
				.map(p -> p.type() == FType.LITERAL || p.type() == FType.NOT ? write(p) : "(" + write(p) + ")")
				.collect(Collectors.joining(operator));
	}

	/**
	 * Splits a formula for select into statements, one for each symbol. This is the
	 * reverse of {@link #readSelect}: in "A or not B", the last positive symbol is
	 * the selected one.
	 */
	public static List<String> writeSelects(final Formula formula) {
		if (formula.type() == FType.AND) {
			return parts(formula).stream().flatMap(p -> writeSelects(p).stream()).toList();
		}
		if (formula.type() == FType.LITERAL && ((Literal) formula).phase()) {
			return List.of("select " + write(formula));
		}
		if (formula.type() == FType.OR) {
			List<Formula> parts = parts(formula);
			Formula target = parts.getLast();
			if (target.type() == FType.LITERAL && ((Literal) target).phase()) {
				Formula condition = formula.factory().not(formula.factory().or(parts.subList(0, parts.size() - 1)));
				return List.of("select " + write(target) + " if " + write(condition.nnf()));
			}
		}
		throw new IllegalArgumentException("Kconfig cannot select " + formula);
	}

	private static List<Formula> parts(final Formula formula) {
		return StreamSupport.stream(formula.spliterator(), false).toList();
	}
}
