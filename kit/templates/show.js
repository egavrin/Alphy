// The line table of the ready plan show.plan (content base plan, C1.7): one picture entry of the content base on the large picture card of the
// stage, the source line of the entry under it, and a caption. The drawing box has the ratio of the picture file, and the picture fills it. The host
// covers the card with a photo and keeps its ratio, and a cut-out picture stands on the tint of the card (docs/tool-integration.md).
// The reply names the entry by its id. The kit writes the source line from the credit and the link of the entry, so the model writes none.

import { parseExpression, show } from "../src/dsl.js";
import { CAPTION, NARRATION, WIDTH, isText } from "../src/form-base.js";
import { entryOf, pictureBox, soundOf, useShapes } from "../src/library.js";
import { wordOf } from "../src/words.js";

const FORM = "the picture is picture(ID), with the id of a picture of the list under the request in quotes";

/** The fault of the line picture = picture(ID): one id in quotes of a picture entry with a file that the call has. */
function pictureFault(tree) {
  if (tree.k !== "call" || tree.name !== "picture" || tree.args.length !== 1 || Object.keys(tree.named).length || !isText(tree.args[0])) return FORM;
  return entryOf(tree.args[0].v)?.kind === "object" ? null : `the base has no picture ${JSON.stringify(tree.args[0].v)}. Write the id of a picture of the list under the request`;
}

/** The text of the source line of an entry: its credit and the site of its link, or null when it has neither. */
export function sourceText(entry) {
  const site = /^https:\/\/([^/?#]+)/.exec(entry.source?.link ?? "")?.[1]?.replace(/^www\./, "");
  return [entry.source?.credit, site].filter(Boolean).join(" · ") || null;
}

export const SHOW = {
  word: "show",
  text: "picture, caption, and say",
  values: [],
  whole: { line: "picture", count: 1, fault: "show: the screen needs a line picture = picture(ID) with no fault" },
  // The picture box comes with the picture line, so the first frame waits for it and no part moves later.
  first: "picture",
  lines: [{ name: "picture", part: true, fault: pictureFault }, CAPTION, NARRATION],
  /**
   * The box of the picture: its longer side is WIDTH, and the other side keeps the ratio of the file. A vector figure fills a square box as its
   * library line draws it. The source line comes with the picture, and the caption is the last node, so a caption that comes later moves no node.
   * When the entry names a sound that the call has, a sound button under the source line plays it (content base plan, C2.4).
   */
  fill({ line, lang }) {
    const entry = line("picture") && entryOf(line("picture").tree.args[0].v).entry, caption = line("caption") ? show(line("caption").tree) : undefined;
    if (!entry) return { width: String(WIDTH), height: String(WIDTH), shapes: "", caption };
    const [width, height] = entry.file ? pictureBox(entry).map((side) => String(Math.round((side * WIDTH) / 100))) : [WIDTH, WIDTH].map(String), source = sourceText(entry);
    const shapes = entry.file ? `image(0, 0, ${width}, ${height}, ${JSON.stringify(entry.id)})`
      : useShapes(parseExpression(`use(${JSON.stringify(entry.id)}, ${WIDTH / 2}, ${WIDTH / 2}, ${WIDTH})`), lang, [WIDTH, WIDTH]).shapes.join(", ");
    const sound = soundOf(entry.sound) && { sound: JSON.stringify(entry.sound), listen: JSON.stringify(wordOf(lang, "Listen")), heard: "0" };
    return { width, height, shapes, caption, source: source ? JSON.stringify(source) : undefined, ...sound };
  },
};
