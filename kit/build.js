// Builds the sandbox bundle of the kit and the prompt asset of the app, and copies the saved plans for the device tests.
//   bun kit/build.js           writes kit/src/icons.js and kit/src/plans.js, app/src/main/assets/appfile/kit.js and prompt.json, and the test assets
//                              of app/src/androidTest/assets, with the test base of the content base (content/ with the test pictures of the kit)
//   bun kit/build.js --check   writes nothing, and exits 1 when a file that the build writes differs or a copied plan has no source
//   bun kit/build.js --sheet DIR   also writes the review sheet of the elements of the library (kit/sheet.js) to DIR, in the light and the dark theme
// The sandbox evaluates plain script text, not modules, so the bundle is one script with no import and no export.
// The bundle also holds the run-time as text: the emitter puts it into the source of each app. Bun's minifier makes that
// text, so the bundle depends on the version of Bun (kit/README.md names the version of the checked-in bundle).

import { existsSync, mkdirSync, readFileSync, readdirSync, unlinkSync, writeFileSync } from "node:fs";
import { basename, dirname, join, posix } from "node:path";
import { fileURLToPath } from "node:url";
import { LEVELS, PROMPT, changeText, repairText, templateChangeText, templateRepairText, templateRestText, tellingText, templateTellingText } from "./prompt.js";
import { WALKS } from "./src/form-base.js";
import { DATA_HEAD, TEMPLATE_HEAD } from "./src/ready.js";
import { runtime } from "./src/emit.js";
import { useEntries } from "./src/library.js";
import { catalogText, checkBase, countryNames, indexEntries, outputs as contentOutputs } from "../content/build.js";

/**
 * The modules of the bundle in dependency order, by their path from kit/src: each one imports only modules before it. The line tables of the
 * ready plans are in kit/templates.
 */
const MODULES = ["icons", "dsl", "kinds", "core", "words", "parts", "check", "rows", "draw", "drag", "run", "emit", "change", "form-base", "elements", "library", "form-data", "plans", "neat", "svg",
  ...["scene", "items", "cells", "compare", "table", "chart", "plot", "nodata", "collect", "predict", "show", "set", "read", "picture", "photos"].map((word) => `../templates/${word}`), "ready", "template", "compile"];
const at = (path) => fileURLToPath(new URL(path, import.meta.url));
/** The host's sources of its icon names (ToolUiCatalog.icons): the shell glyphs and the domain icons. */
const HOST_SOURCES = ["ToolUiCatalog", "ToolIcons"].map((name) => at(`../app/src/main/java/com/alpha/assistant/tools/${name}.kt`));

/**
 * The text of src/icons.js: each icon name that the host's validator takes, in the host's order: shellIcons of ToolUiCatalog.kt,
 * then the keys of paths of ToolIcons.kt. The build writes it, so the kit and the host cannot differ, and only parts.js imports it.
 */
export function iconModule(catalog = readFileSync(HOST_SOURCES[0], "utf8"), icons = readFileSync(HOST_SOURCES[1], "utf8")) {
  const shell = /\bshellIcons\s*=\s*setOf\(([^)]*)\)/.exec(catalog)?.[1], domain = [...icons.matchAll(/^\s*"(\w+)" to "/gm)].map((match) => match[1]);
  if (!shell || !domain.length) throw new Error("kit/build.js: no icon names in ToolUiCatalog.kt shellIcons or in ToolIcons.kt paths");
  const names = [...[...shell.matchAll(/"(\w+)"/g)].map((match) => match[1]), ...domain];
  return `// Built by kit/build.js from ToolUiCatalog.kt shellIcons and the keys of ToolIcons.kt paths. Do not edit: run bun kit/build.js.

/** Each icon name of Alphy (ToolUiCatalog.icons). Only the compile step reads it. */
export const HOST_ICONS = ${JSON.stringify(names)};
`;
}

/** The test pictures of the kit (job C1, C1.11): a content base of their own, which the test assets and a run of the sources add to the base. */
export const TEST_CONTENT = at("test/fixtures/content");
/**
 * The test base: the checked entries of content/ and of the test pictures. It goes to app/src/androidTest/assets/content, where the device tests
 * read it (ContentBase.kt), and a run of the sources in Bun takes it as its entries. The test pictures are no entries of the shipped base.
 */
export async function testBase() {
  // The build already evaluates this module, so checkBase must not import it again for the run-time text.
  runtime.text ||= await runtimeText();
  const main = await checkBase(), test = await checkBase(TEST_CONTENT, main.filter((one) => one.index).map((one) => one.index));
  const faults = test.flatMap((one) => one.faults.map((fault) => `${one.dir}: ${fault}`));
  if (faults.length) throw new Error(`kit/test/fixtures/content: ${faults.join("; ")}`);
  return { main, test };
}
// The bundle holds no catalog: the host gives the entries of each call. A run of the sources (the kit tests, modelcheck.js, the golden check)
// imports this module, so it gets the entries of the test base here.
useEntries([...indexEntries(), ...indexEntries(TEST_CONTENT)]);

/** The text of src/plans.js: the ready plan of each template (kit/templates/WORD.plan) by its word. */
export function plansModule(directory = at("templates")) {
  const plans = Object.fromEntries(plansIn(directory).sort().map((path) => [basename(path, ".plan"), readFileSync(path, "utf8")]));
  return `// Built by kit/build.js from kit/templates. Do not edit: run bun kit/build.js.

/** The ready plan of each template by its word (kit/README.md, section "Ready plans"). */
export const PLANS = ${JSON.stringify(plans, null, 1)};
`;
}

/** A module of the kit as [name, text]. The icon names and the ready plans come from their sources, so the bundle never holds an old copy. */
const source = (name) => [name, name === "icons" ? iconModule() : name === "plans" ? plansModule() : readFileSync(at(`src/${name}.js`), "utf8")];
const scanner = new Bun.Transpiler({ loader: "js" });

/**
 * The modules [[name, text]] as one script. Each module keeps a scope of its own and shares only its exported names, so two
 * modules can use one name for their own helpers. An import names a module before it and names that it exports, and an
 * export line declares one function, class, or const, or exports again names that a module before it exports
 * (export { a, b } from "./x.js";). The build refuses each other form.
 */
export function script(modules) {
  const exported = new Map();
  return modules.map(([name, text]) => {
    const names = [], again = [], known = (list, from) => list.split(", ").every((one) => exported.get(from)?.has(one));
    // A module of kit/src and a line table of kit/templates import each other by a path such as "./dsl.js" or "../src/dsl.js".
    const body = text.replace(/^import (.*);$/gm, (line, what) => {
      const [, list, from] = /^\{ ([\w$, ]+) \} from "\.\.?\/(?:(?:src|templates)\/)?([\w-]+)\.js"$/.exec(what) ?? [];
      if (!list || !known(list, from)) throw new Error(`kit/src/${name}.js: the build cannot keep this import: ${line}`);
      return "";
    }).replace(/^export \{ ([\w$, ]+) \} from "\.\.?\/(?:(?:src|templates)\/)?([\w-]+)\.js";$/gm, (line, list, from) => {
      if (!known(list, from)) throw new Error(`kit/src/${name}.js: the build cannot keep this export: ${line}`);
      // The script declares each exported name once, so a name that a module exports again gets no second declaration.
      again.push(...list.split(", "));
      return "";
    }).replace(/^export ((?:async )?(?:function|class|const) ([\w$]+))/gm, (_, declaration, one) => { names.push(one); return declaration; });
    const left = /^(?:import|export)\b.*$/m.exec(body);
    if (left) throw new Error(`kit/src/${name}.js: the build cannot remove this line: ${left[0]}`);
    // export const a = 1, b = 2 would share only a.
    const all = scanner.scan(text).exports, shared = [...names, ...again];
    if (all.length !== shared.length) throw new Error(`kit/src/${name}.js: an export line declares one name: ${all.filter((one) => !shared.includes(one)).join(", ")}`);
    exported.set(basename(name), new Set(shared));
    return `// ${name}.js\nconst { ${names.join(", ")} } = (() => {\n${body}\nreturn { ${names.join(", ")} };\n})();\n`;
  }).join("");
}

/** The line of each module that keeps its messages (dsl.js MESSAGES). */
const MESSAGES = /^const MESSAGES = true;$/m;

/** The text of a module for the run-time: without its MESSAGES line. A module that names MESSAGES with no such line is an error of the build. */
export function withoutMessages(name, text) {
  if (/\bMESSAGES\b/.test(text) && !MESSAGES.test(text)) throw new Error(`kit/src/${name}.js: the build takes out only the line const MESSAGES = true;`);
  return text.replace(MESSAGES, "");
}

/**
 * The text of the run-time that the emitter puts into the source of each app, before `return handle(input, <data>);`.
 * The source is a function body, so handle and __handle are locals of the app's function and the global object gets no name.
 * Each module comes without its MESSAGES line, and define makes the name false, so the minifier leaves out each message that only
 * the compile step reads. Bun 1.3.9 folds a constant of a module with an import into no other line, so a false const is not enough.
 * Each module goes to Bun.build at a fixed path, never at its path in the checkout: Bun 1.3.9 gives other short names for other
 * paths (K1 fix 1: a checkout at another path wrote another bundle), so the text depends on the sources only.
 */
export async function runtimeText() {
  const entry = "/kit-runtime-entry.js";
  const modules = Object.fromEntries(MODULES.map((name) => [posix.join("/kit/src", `${name}.js`), withoutMessages(name, source(name)[1])]));
  const built = await Bun.build({ entrypoints: [entry], files: { [entry]: 'import { handle } from "/kit/src/run.js";\n__handle(handle);\n', ...modules },
    minify: true, format: "iife", target: "browser", define: { MESSAGES: "false" } });
  if (!built.success) throw new AggregateError(built.logs, "kit/build.js: Bun.build of the run-time failed");
  return `let handle;const __handle=(f)=>{handle=f};\n${(await built.outputs[0].text()).trim()}`;
}

/**
 * The bundle defines globalThis.compileStep (one step of the host: the read of a reply, the merge, and the compile), globalThis.previewStep
 * (compile.js: the frame of the lines so far of a stream, for the preview of the stage), and no other global.
 * The script of the host (AppFileCompiler.kt) calls only it.
 */
export async function bundle() {
  return `// Built by kit/build.js from kit/src with Bun ${Bun.version}. Do not edit: run bun kit/build.js.\n(() => {\n"use strict";\n${script(MODULES.map(source))}runtime.text = ${JSON.stringify(await runtimeText())};\nglobalThis.compileStep = compileStep;\nglobalThis.previewStep = previewStep;\n})();\n`;
}

/**
 * The prompt asset of the app (prompt.json): the four sections of kit/prompt.md, and the task texts of a repair call and a change call
 * with the placeholders {{task}}, {{plan}}, {{faults}}, and {{request}}. The host puts the plan with no newline at its end, and the faults
 * joined by "\n- ", so a filled template is the text of repairText and changeText (prompt.js). No prompt text is typed in Kotlin.
 * The template prompt adds its section (template), the task texts of its repair and change calls with the same placeholders
 * (templateRepairTask, templateChangeTask), and templateHead, the source of the pattern that tells a template file from an app file (src/ready.js).
 * templateRestTask is the task text of the call for the missing lines of a template call that stopped early, with {{task}} and {{plan}}.
 * templateData is the section of the template call of the data family (block 2 plan, D1): it shares the repair, change, and rest task texts.
 * dataHead is the source of the pattern of the first line of a data form (src/ready.js DATA_HEAD). pictureLevels is the level text of each mode (prompt.js LEVELS).
 * templatePhotos is the host line of a spoken screen that may show web photos: it offers the template photos (templates/photos.js). walks is
 * the walk of each listener (src/form-base.js WALKS): the host checks a spoken answer with no screen by it (TellingCheck.kt).
 */
export const promptAsset = () => ({ system: PROMPT.System, repair: PROMPT.Repair, dialogue: PROMPT.Dialogue, change: PROMPT.Change,
  repairTask: repairText({ task: "{{task}}", plan: "{{plan}}", faults: ["{{faults}}"] }), changeTask: changeText({ request: "{{request}}", plan: "{{plan}}" }),
  template: PROMPT.Template, templateLibrary: PROMPT["Template library"], templatePhotos: PROMPT["Template photos"], templateRepairTask: templateRepairText({ task: "{{task}}", plan: "{{plan}}", faults: ["{{faults}}"] }),
  templateChangeTask: templateChangeText({ request: "{{request}}", plan: "{{plan}}" }), templateRestTask: templateRestText({ task: "{{task}}", plan: "{{plan}}" }),
  templateHead: TEMPLATE_HEAD.source, templateData: PROMPT["Template data"], dataHead: DATA_HEAD.source, pictureLevels: LEVELS,
  walks: WALKS, telling: Object.fromEntries(Object.keys(WALKS).map((key) => [key, tellingText(key)])), templateTelling: Object.fromEntries(Object.keys(WALKS).map((key) => [key, templateTellingText(key)])) });

/** The plan files of a directory. */
export const plansIn = (directory) => readdirSync(directory).filter((name) => name.endsWith(".plan")).map((name) => join(directory, name));

/** The copy of each plan file in to, and null as the text of a copy in to whose plan is gone: the build deletes it. */
export function planCopies(plans, to) {
  const names = plans.map((path) => basename(path));
  const gone = existsSync(to) ? readdirSync(to).filter((name) => name.endsWith(".plan") && !names.includes(name)) : [];
  return [...plans.map((path) => [join(to, basename(path)), readFileSync(path, "utf8")]), ...gone.map((name) => [join(to, name), null])];
}

/**
 * The test base in the test assets (content/catalog.json and the files of the test pictures): its catalog lists the entries of content/ and the
 * test pictures, and the device tests open the files of content/ from the app assets (ContentBase.kt). The index of the test pictures stays
 * in kit/test/fixtures/content/index.
 */
async function testContent() {
  const { main, test } = await testBase(), assets = at("../app/src/androidTest/assets/content"), own = contentOutputs(test, TEST_CONTENT, assets);
  const catalog = join(assets, "catalog.json");
  return [...own.filter(([path]) => path !== catalog), [catalog, catalogText([...main, ...test].filter((one) => one.index), countryNames())]];
}

/**
 * The requests of the stand of the content base (content base plan, C1.9), sets A and B of modelcheck.js, for LibrarySearchTest#standFound: the
 * device test writes the entries that the search found for each request, and modelcheck.js sends them as the candidates of the request.
 */
const standRequests = () => JSON.stringify({ requests: ["tuning", "final"].flatMap((name) => JSON.parse(readFileSync(at(`test/fixtures/template-stand-${name}.json`), "utf8"))
  .map(({ id, request, entry }) => ({ id, text: request, entry }))) }, null, 1) + "\n";

/** The fixtures that share a name with a case of the corpus: the pictures of AppFileLookTest and kit/look.js show them beside the saved plans. */
export const LOOK_FIXTURES = ["water-ko", "units-pl", "shopping", "habits", "price-filter", "look-water-ko", "look-shopping-it", "mock-water-ko", "mock-units-pl", "mock-shopping-it", "mock-habits-uk", "mock-price-filter", "look-deck-es", "look-guide-es"].map((name) => at(`test/fixtures/${name}.plan`));

/**
 * Each file that the build writes, with its text. The device tests also read the test plans of the node table, the lists, the render work limit, the cards, the free forms, the shapes, the reply at the byte limit, and a model beside a drawing, and the look fixtures.
 * The plans that a model wrote (test/fixtures/model) go to a directory of their own, appfile/model, with their index: the device test reads the request of each plan.
 * The template files (test/fixtures/template: the examples and the cap files) go to appfile/template.
 */
export const outputs = async () => [[at("src/icons.js"), iconModule()], [at("src/plans.js"), plansModule()], [at("../app/src/main/assets/appfile/kit.js"), await bundle()],
  ...await testContent(),
  ...["names", "search"].map((name) => [at(`../app/src/androidTest/assets/library/${name}.json`), readFileSync(at(`test/fixtures/library-${name}.json`), "utf8")]),
  [at("../app/src/androidTest/assets/library/stand.json"), standRequests()],
  [at("../app/src/main/assets/appfile/prompt.json"), JSON.stringify(promptAsset(), null, 2) + "\n"],
  ...planCopies([...plansIn(at("plans")), ...["nodes", "looks", "lists", "rich", "cards", "free", "shapes", "bytes", "model"].map((name) => at(`test/${name}.plan`)), ...LOOK_FIXTURES],
    at("../app/src/androidTest/assets/appfile")),
  ...planCopies(plansIn(at("test/fixtures/model")), at("../app/src/androidTest/assets/appfile/model")),
  ...planCopies(plansIn(at("test/fixtures/template")), at("../app/src/androidTest/assets/appfile/template")),
  [at("../app/src/androidTest/assets/appfile/model/index.json"), readFileSync(at("test/fixtures/model/index.json"), "utf8")]];

if (import.meta.main) {
  const check = process.argv.includes("--check");
  let differs = 0;
  for (const [path, text] of await outputs()) {
    // A picture of the test base is bytes, each other output is text.
    if (text === null ? !existsSync(path) : existsSync(path) && (Buffer.isBuffer(text) ? readFileSync(path).equals(text) : readFileSync(path, "utf8") === text)) continue;
    if (check) { console.error(`${text === null ? "no source" : "differs"}: ${path}`); differs++; continue; }
    if (text === null) { unlinkSync(path); console.log(`deleted ${path}`); continue; }
    mkdirSync(dirname(path), { recursive: true });
    writeFileSync(path, text);
    console.log(`wrote ${path}`);
  }
  const sheet = process.argv.indexOf("--sheet");
  if (sheet > 0) {
    const { elementCells, sheetPages } = await import("./sheet.js");
    for (const [name, text] of await sheetPages(elementCells(), "library-elements")) { mkdirSync(process.argv[sheet + 1], { recursive: true }); writeFileSync(join(process.argv[sheet + 1], name), text); console.log(`wrote ${join(process.argv[sheet + 1], name)}`); }
  }
  // The minified run-time depends on the version of Bun: a different version can be the only difference.
  if (differs) { console.error(`Run bun kit/build.js to write them. This check ran with Bun ${Bun.version}.`); process.exit(1); }
}
