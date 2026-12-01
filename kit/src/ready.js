// The registry of the ready plans (kit/README.md, section "Ready plans"): each template is a ready plan (kit/templates/WORD.plan, in the module
// plans.js that kit/build.js writes) and its line table (kit/templates/WORD.js). template.js reads, merges, fills, and builds a template file
// with the entry of its word. A test can add a ready plan with register.

import { PLANS } from "./plans.js";
import { SCENE } from "../templates/scene.js";
import { ITEMS } from "../templates/items.js";
import { CELLS } from "../templates/cells.js";
import { COMPARE } from "../templates/compare.js";
import { TABLE } from "../templates/table.js";
import { CHART } from "../templates/chart.js";
import { PLOT } from "../templates/plot.js";
import { NODATA } from "../templates/nodata.js";
import { COLLECT } from "../templates/collect.js";
import { PREDICT } from "../templates/predict.js";
import { SHOW } from "../templates/show.js";
import { SET } from "../templates/set.js";
import { READ } from "../templates/read.js";
import { PICTURE } from "../templates/picture.js";
import { PHOTOS } from "../templates/photos.js";

/** The entry of each template by its word: its line table and its ready plan as plan. */
export const READY = {};
/** Adds the line table with its ready plan to the registry, and returns the entry. */
export function register(table, plan) {
  READY[table.word] = { ...table, plan };
  return READY[table.word];
}
// The explain family first, then the data family, then the tasks (stage B), then show, set, and read (content base), then the pictures: placeOf
// takes the first table that names a line.
for (const table of [SCENE, ITEMS, CELLS, COMPARE, TABLE, CHART, PLOT, NODATA, COLLECT, PREDICT, SHOW, SET, READ, PICTURE, PHOTOS]) register(table, PLANS[table.word]);

/**
 * The surface style of the drawing of each form head of templateHead (app/src/main/assets/appfile/prompt.json), which the host reads
 * (SurfaceStyle.kt): a scene with a sky and a ground, a card of shapes and pictures with no sky and no ground, or a flat data visual. The kit
 * writes only this fact: the rules of the style are in the host. style.test.js pins the keys to templateHead.
 */
export const FORMS = {
  scene: "scene", // the free shapes, the elements, and the pictures of a scene
  predict: "scene", // the free shapes of the experiment of a task
  items: "shapes", // a sign and a label
  collect: "shapes", // the pieces to count and their places
  show: "shapes", // one picture of the base
  set: "shapes", // pictures in tiles
  read: "shapes", // the tiles of the units of a word, and its picture
  cells: "flat", // a count of cells with its share in percent: a number visual
  compare: "flat", // rows of values: a data visual with no drawing
  table: "flat", // rows and columns of values, with no drawing
  chart: "flat", // a chart of values
  plot: "flat", // values on two number axes
  nodata: "flat", // a text that no source holds the values, with no drawing
  picture: "flat", // an SVG picture, drawn as its SVG says
  photos: "flat", // no drawing: the host shows web photos in the place of the picture
};
/** The words of the data family. */
export const DATA_WORDS = new Set(Object.values(READY).filter((entry) => entry.family === "data").map((entry) => entry.word));
/** The first line of a template file that the app ships, with the word as group 1 (prompt.json templateHead). */
export const TEMPLATE_HEAD = new RegExp(`^\\s*(${Object.keys(READY).join("|")})\\s*\\(`);
/** The first line of a data form, as the host tells it (prompt.json dataHead): a spoken change of such a screen is a new data screen. */
export const DATA_HEAD = new RegExp(`^\\s*(?:${[...DATA_WORDS].join("|")})\\s*\\(`);
