'use strict';
/**
 * Language definitions for Codebase City.
 * Everything here is static-analysis heuristics applied to REAL file content:
 *  - complexity: approximate cyclomatic complexity = 1 + count of branching
 *    constructs (keywords / operators) for the language.
 *  - imports: regex extraction of import/include/require statements.
 *  - symbols: top-level-ish declaration names used to resolve same-package
 *    references (Kotlin/Java) and imports to files.
 */

const LANGUAGES = {
  kotlin: {
    exts: ['.kt', '.kts'],
    color: 0xa97bff,
    label: 'Kotlin',
    lineComment: ['//'],
    branchRe: /\b(if|when|for|while|catch|else\s+if)\b|&&|\|\||\?\./g,
    importsRe: /^[ \t]*import[ \t]+([\w.*]+)[ \t]*$/gm,
    packageRe: /^[ \t]*package[ \t]+([\w.]+)/m,
    symbolRes: [
      /\b(?:class|interface|object)\s+(\w+)/g,
      /\bfun\s+(?:<[^>]*>\s+)?(?:[\w.?]+\.)?(\w+)\s*\(/g,
      /\btypealias\s+(\w+)/g,
    ],
  },
  java: {
    exts: ['.java'],
    color: 0xe76f00,
    label: 'Java',
    lineComment: ['//'],
    branchRe: /\b(if|for|while|case|catch|else\s+if)\b|&&|\|\||\?\s/g,
    importsRe: /^[ \t]*import[ \t]+(?:static[ \t]+)?([\w.*]+)[ \t]*;/gm,
    packageRe: /^[ \t]*package[ \t]+([\w.]+)[ \t]*;/m,
    symbolRes: [
      /\b(?:class|interface|enum)\s+(\w+)/g,
      /\b(?:public|protected|private|static|\s)+[\w<>[\]]+\s+(\w+)\s*\(/g,
    ],
  },
  javascript: {
    exts: ['.js', '.jsx', '.mjs', '.cjs'],
    color: 0xf7df1e,
    label: 'JavaScript',
    lineComment: ['//'],
    branchRe: /\b(if|for|while|case|catch|else\s+if)\b|&&|\|\||\?\s/g,
    importsRe: [
      /import\s+(?:[\w*{}\s,]+\s+from\s+)?['"]([^'"]+)['"]/g,
      /export\s+(?:[\w*{}\s,]+\s+from\s+)?['"]([^'"]+)['"]/g,
      /require\(\s*['"]([^'"]+)['"]\s*\)/g,
      /import\(\s*['"]([^'"]+)['"]\s*\)/g,
    ],
    packageRe: null,
    symbolRes: [/\b(?:function|class)\s+(\w+)/g, /\bconst\s+(\w+)\s*=\s*(?:async\s*)?(?:function|\()/g],
  },
  typescript: {
    exts: ['.ts', '.tsx'],
    color: 0x3178c6,
    label: 'TypeScript',
    lineComment: ['//'],
    branchRe: /\b(if|for|while|case|catch|else\s+if)\b|&&|\|\||\?\s/g,
    importsRe: [
      /import\s+(?:type\s+)?(?:[\w*{}\s,]+\s+from\s+)?['"]([^'"]+)['"]/g,
      /export\s+(?:type\s+)?(?:[\w*{}\s,]+\s+from\s+)?['"]([^'"]+)['"]/g,
      /require\(\s*['"]([^'"]+)['"]\s*\)/g,
      /import\(\s*['"]([^'"]+)['"]\s*\)/g,
    ],
    packageRe: null,
    symbolRes: [/\b(?:function|class|interface|enum)\s+(\w+)/g],
  },
  python: {
    exts: ['.py'],
    color: 0x4b8bbe,
    label: 'Python',
    lineComment: ['#'],
    branchRe: /\b(if|elif|for|while|except|case)\b|\band\b|\bor\b/g,
    importsRe: [
      /^[ \t]*import[ \t]+([\w.]+)/gm,
      /^[ \t]*from[ \t]+([\w.]+)[ \t]+import/gm,
    ],
    packageRe: null,
    symbolRes: [/\b(?:def|class)\s+(\w+)/g],
  },
  go: {
    exts: ['.go'],
    color: 0x00add8,
    label: 'Go',
    lineComment: ['//'],
    branchRe: /\b(if|for|case|select)\b|&&|\|\|/g,
    importsRe: /"([^"]+)"/g, // refined in extractor (only inside import block)
    packageRe: /^package\s+(\w+)/m,
    symbolRes: [/\bfunc\s+(?:\([^)]*\)\s*)?(\w+)/g, /\btype\s+(\w+)/g],
  },
  rust: {
    exts: ['.rs'],
    color: 0xdea584,
    label: 'Rust',
    lineComment: ['//'],
    branchRe: /\b(if|for|while|match)\b|&&|\|\|/g,
    importsRe: /^\s*use\s+([\w:]+)/gm,
    packageRe: null,
    symbolRes: [/\b(?:fn|struct|enum|trait)\s+(\w+)/g],
  },
  c: {
    exts: ['.c', '.h'],
    color: 0x8f8f8f,
    label: 'C',
    lineComment: ['//'],
    branchRe: /\b(if|for|while|case)\b|&&|\|\||\?\s/g,
    importsRe: /^[ \t]*#[ \t]*include[ \t]*"([^"]+)"/gm,
    packageRe: null,
    symbolRes: [],
  },
  cpp: {
    exts: ['.cpp', '.cc', '.cxx', '.hpp', '.hh'],
    color: 0xf34b7d,
    label: 'C++',
    lineComment: ['//'],
    branchRe: /\b(if|for|while|case|catch)\b|&&|\|\||\?\s/g,
    importsRe: /^[ \t]*#[ \t]*include[ \t]*"([^"]+)"/gm,
    packageRe: null,
    symbolRes: [/\b(?:class|struct)\s+(\w+)/g],
  },
  csharp: {
    exts: ['.cs'],
    color: 0x178600,
    label: 'C#',
    lineComment: ['//'],
    branchRe: /\b(if|for|while|case|catch|else\s+if)\b|&&|\|\||\?\s/g,
    importsRe: /^[ \t]*using[ \t]+([\w.]+)[ \t]*;/gm,
    packageRe: /^namespace\s+([\w.]+)/m,
    symbolRes: [/\b(?:class|interface|record|struct)\s+(\w+)/g],
  },
  ruby: {
    exts: ['.rb'],
    color: 0xcc342d,
    label: 'Ruby',
    lineComment: ['#'],
    branchRe: /\b(if|elsif|unless|for|while|when|rescue)\b|&&|\|\|/g,
    importsRe: /^[ \t]*require(?:_relative)?[ \t]+['"]([^'"]+)['"]/gm,
    packageRe: null,
    symbolRes: [/\b(?:def|module|class)\s+([\w:]+)/g],
  },
  php: {
    exts: ['.php'],
    color: 0x8993be,
    label: 'PHP',
    lineComment: ['//'],
    branchRe: /\b(if|elseif|for|while|case|catch)\b|&&|\|\|/g,
    importsRe: /^[ \t]*use[ \t]+([\w\\]+)/gm,
    packageRe: /^namespace\s+([\w\\]+)/m,
    symbolRes: [/\b(?:class|interface|trait|function)\s+(\w+)/g],
  },
  swift: {
    exts: ['.swift'],
    color: 0xf05138,
    label: 'Swift',
    lineComment: ['//'],
    branchRe: /\b(if|guard|for|while|case|catch)\b|&&|\|\|/g,
    importsRe: /^[ \t]*import[ \t]+([\w.]+)/gm,
    packageRe: null,
    symbolRes: [/\b(?:class|struct|enum|protocol)\s+(\w+)/g],
  },
  scala: {
    exts: ['.scala'],
    color: 0xdc322f,
    label: 'Scala',
    lineComment: ['//'],
    branchRe: /\b(if|for|while|case|catch)\b|&&|\|\|/g,
    importsRe: /^[ \t]*import[ \t]+([\w.{*]+)/gm,
    packageRe: /^package\s+([\w.]+)/m,
    symbolRes: [/\b(?:class|object|trait)\s+(\w+)/g],
  },
  shell: {
    exts: ['.sh', '.bash'],
    color: 0x89e051,
    label: 'Shell',
    lineComment: ['#'],
    branchRe: /\b(if|elif|for|while|case)\b|&&|\|\|/g,
    importsRe: /^[ \t]*(?:source|\.)[ \t]+(\S+)/gm,
    packageRe: null,
    symbolRes: [],
  },
};

const EXT_TO_LANG = {};
for (const [lang, def] of Object.entries(LANGUAGES)) {
  for (const ext of def.exts) EXT_TO_LANG[ext] = lang;
}

const LANG_LABEL = Object.fromEntries(Object.entries(LANGUAGES).map(([k, v]) => [k, v.label]));

module.exports = { LANGUAGES, EXT_TO_LANG, LANG_LABEL };
