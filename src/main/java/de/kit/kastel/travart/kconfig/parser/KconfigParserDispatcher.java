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

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.antlr.runtime.ANTLRStringStream;
import org.antlr.runtime.CommonTokenStream;
import org.antlr.runtime.RecognitionException;
import org.antlr.runtime.tree.CommonTree;

/**
 * Invoke ANTLR-generated parser on a Kconfig file.
 */
public class KconfigParserDispatcher {

	/** Reads a file and all files that it includes with <code>source</code>. */
	public CommonTree parse(Path file) throws IOException {
		String text = KconfigPreprocessor.prepare(KconfigIncludes.readText(file));
		return parse(text, new KconfigIncludes(file, text));
	}

	/** Reads a text. Included files are left out, because their folder is not known. */
	public CommonTree parse(String parsed) throws IOException {
		String text = KconfigPreprocessor.prepare(parsed);
		return parse(text, new KconfigIncludes(null, text));
	}

	private static CommonTree parse(String text, KconfigIncludes includes) throws IOException {
		try {
			CommonTree tree = parse(text, null, includes);
			// A file without any statement
			return tree == null ? new CommonTree() : tree;
		} catch (UncheckedIOException e) {
			throw e.getCause();
		}
	}

	/**
	 * Without the check, ANTLR skips invalid parts of the file and the resulting
	 * model would silently differ from the file.
	 *
	 * @param name is a part of the error messages, or null for the main file
	 */
	static CommonTree parse(String text, String name, KconfigIncludes includes) throws IOException {
		ANTLRStringStream stream = new ANTLRStringStream(text);
		stream.name = name;
		LKCLexer lexer = new LKCLexer(stream);
		LKCParser parser = new LKCParser(new CommonTokenStream(lexer));
		parser.setIncludes(includes);
		CommonTree tree;
		try {
			tree = parser.input().getTree();
		} catch (RecognitionException e) {
			throw new IOException(e);
		}
		List<String> errors = new ArrayList<>(lexer.getErrors());
		errors.addAll(parser.getErrors());
		if (!errors.isEmpty()) {
			throw new IOException("Invalid Kconfig: " + String.join("; ", errors));
		}
		return tree;
	}
}
