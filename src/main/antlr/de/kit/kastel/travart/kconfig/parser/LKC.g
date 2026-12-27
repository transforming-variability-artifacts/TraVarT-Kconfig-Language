// vim: ft=antlr
// Vim's syntax file for ANTLR grammars seems to be obsolete...
/**
* Copyright (c) 2023 Kaan Berk Yaman
* Copyright (c) 2009 Steven She
* All rights reserved. This program and the accompanying materials
* are made available under the terms of the Eclipse Public License v1.0
* which accompanies this distribution, and is available at
* http://www.eclipse.org/legal/epl-v10.html
*
* The original version of this file can be found under
* https://code.google.com/archive/p/kconfig-g/
*
* Contributors:
*   Steven She - initial API and implementation
*   Kaan Berk Yaman - KFeature adaptation and minor bug fixes
*/
grammar LKC;

options {
  language = Java;
  output = AST;
  ASTLabelType = CommonTree;
}

tokens {
  BLOCK;
  INT='int';
  HEX='hex';
  STRING='string';
  BOOL='bool';
  BOOLEAN='boolean';
  TRISTATE='tristate';
  AND='&&';
  OR='||';
  NOT='!';
  EQUAL='=';
  UNEQUAL='!=';
  LESS='<';
  LESS_EQUAL='<=';
  GREATER='>';
  GREATER_EQUAL='>=';
}

@header {
package de.kit.kastel.travart.kconfig.parser;
import java.io.IOException;
// Required for parsing of source statements
}

@members {
  public String baseDir;

  private final List<String> errors = new ArrayList<String>();

  public List<String> getErrors() {
    return errors;
  }

  @Override
  public void emitErrorMessage(String msg) {
    errors.add(msg);
  }

  public String getErrorHeader(RecognitionException e) {
    String msg = super.getErrorHeader(e);
    return getSourceName() == null ? msg : getSourceName() + ": " + msg;
  }
}

@lexer::header {
package de.kit.kastel.travart.kconfig.parser;
}
@lexer::members {
  public String getErrorHeader(RecognitionException e) {
    String msg = super.getErrorHeader(e);
    return getSourceName() == null ? msg : getSourceName() + ": " + msg;
   }

  private final List<String> errors = new ArrayList<String>();

  public List<String> getErrors() {
    return errors;
  }

  @Override
  public void emitErrorMessage(String msg) {
    errors.add(msg);
  }
}

input: stmts+ EOF!;

stmts:
     common_stmt
     | menu_stmt
     | choice_stmt
     | mainmenu_stmt
     ;

block
    : block_stmts* -> ^(BLOCK block_stmts*)
    ;

block_stmts
    : common_stmt
    | menu_stmt
    | choice_stmt
    ;

common_stmt
    : config_stmt
    | source_stmt
    | comment_stmt
    | if_stmt
    | NEWLINE!
    ;


mainmenu_stmt
    : MAINMENU^ prompt NEWLINE!
    ;

/**
FIXME rewrite rule
**/
menu_stmt
    : INDENT* MENU prompt NEWLINE depends_stmt* block INDENT* ENDMENU
    -> ^(MENU prompt depends_stmt* block)
    ;

choice_stmt
    : INDENT* CHOICE WORD? NEWLINE option_stmt+ common_stmt* INDENT* ENDCHOICE
    -> ^(CHOICE WORD? option_stmt+ common_stmt*)
    ;

depends_stmt
    : INDENT!* DEPENDS^ ON!? expr NEWLINE!
    ;

comment_stmt
    : INDENT!* COMMENT^ prompt NEWLINE! depends_stmt*
    ;

source_stmt
@init { CommonTree includetree = null; }
 :
  INDENT* 'source' include_filename=prompt NEWLINE {
//    System.out.println($include_filename.text);
    try {
      CharStream inputstream = null;
      inputstream = new ANTLRFileStream(baseDir + "/" + $include_filename.text);
      LKCLexer innerlexer = new LKCLexer(inputstream);
      LKCParser innerparser = new LKCParser(new CommonTokenStream(innerlexer));
      innerparser.baseDir = baseDir;
      includetree = (CommonTree)(innerparser.input().getTree());
    } catch (IOException fnf) {
      fnf.printStackTrace();
      throw new RuntimeException(fnf);
    }
  }
  -> ^('source' prompt {includetree});



if_stmt
    : INDENT!* if_expr^ NEWLINE! block INDENT!* ENDIF
    ;

config_stmt
    : INDENT!* (CONFIG|MENUCONFIG)^ WORD NEWLINE! option_stmt+
    ;

option_stmt
    : INDENT!+ config_option^ if_expr? NEWLINE!
    ;

config_option
    : type^      (WORD | WORD_QUOTE)? ';'!?
    | DEPENDS^  ON!? expr
    | PROMPT^   (WORD | WORD_QUOTE)
    | SELECT^   WORD
    | DEFAULT^  expr
    | RANGE^    WORD WORD
    | OPTION^   misc_option
    | OPTIONAL
    ;

fragment
type        :  TRISTATE | BOOL | BOOLEAN | INT | STRING | HEX;

fragment
prompt
    : WORD | WORD_QUOTE;

misc_option
    : ENV^ '='! WORD_QUOTE
    | DEFCONFIG_LIST
    ;

/**
Expressions
**/

if_expr
    : IF^ expr
    ;

expr
    : or_expr
    ;

or_expr
    : and_expr (OR^ and_expr)*
    ;

and_expr
    : unary_expr (AND^ unary_expr)*
    ;

unary_expr
    : NOT^ unary_expr
    | equals_expr
    ;

equals_expr
    : primary ((EQUAL|UNEQUAL|LESS|LESS_EQUAL|GREATER|GREATER_EQUAL)^ primary)?
    ;

/**
FIXME
**/
primary
    : atom
    | '('! expr ')'!
    ;

atom: WORD | WORD_QUOTE;

MAINMENU    : 'mainmenu';
CHOICE      : 'choice';
ENDCHOICE   : 'endchoice';
MENU        : 'menu';
ENDMENU     : 'endmenu';
IF          : 'if';
ENDIF       : 'endif';
SOURCE      : 'source';
COMMENT     : 'comment';
CONFIG      : 'config';
MENUCONFIG  : 'menuconfig';
DEPENDS     : 'depends';
ON          : 'on';
SELECT      : 'select';
DEFAULT     : 'default' | 'def_bool' | 'def_tristate' | 'def_int' | 'def_hex' | 'def_string';
RANGE       : 'range';
PROMPT      : 'prompt';
OPTION      : 'option';
ENV         : 'env';
DEFCONFIG_LIST: 'defconfig_list';
OPTIONAL    : 'optional';


NEWLINE
    : ('\r'? '\n')+
    ;

// Only white space at the start of a line has a meaning
INDENT
    : {getCharPositionInLine()==0}?=> (' '|'\t')+
    ;

WS
    : {getCharPositionInLine()>0}?=> (' '|'\t')+
    {
      $channel=HIDDEN;
    }
    ;

WORD
    :
      '-' ('0'..'9')+
    | ('A'..'Z'|'a'..'z'|'0'..'9'|'_'|'/'|'.')+
    | ('0' ('x'|'X'))=>'0' ('x' | 'X') ('0'..'9' | 'a'..'f' | 'A'..'F')+
    ;

WORD_QUOTE
    : '\'' (options {greedy=false;}:ESC|.)* '\''
    {
      setText($text.substring(1,$text.length()-1));
    }
    | '"' (options {greedy=false;}:ESC|.)* '"'
    {
      setText($text.substring(1,$text.length()-1));
    }
    ;

fragment
ESC
    : '\\' ('"'|'\'')
    ;

// KconfigPreprocessor removes help texts and comments and joins continued lines
