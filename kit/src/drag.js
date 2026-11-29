// The pointer events of a surface. A drag of a 3D model on its surface: a pointer that moves along x turns the model around its upright axis (the
// prototype's rule). A tap of a drawing with tap regions: a down and an up in one region set the bound value of the drawing to the value of the region.
// run.js gives each pointer event of a surface to dragged, and the kit's state keeps the drag or the tap that runs in _drag.

import { fixed } from "./draw.js";

/** The turn of a model for each pixel that a drag moves along x, in degrees. */
const DEGREES_PER_PIXEL = 0.6;
/** The drag of a model or the tap of a drawing when none runs, also after each open (run.js handle): the surface, the pointer, and the last place of the pointer. The state field of the drag has its fields (emit.js). */
export const IDLE = Object.freeze({ surface: "", pointer: 0, x: 0, y: 0 });
/** A turn in degrees as a turn from 0 to 360, with 2 decimals. */
const wrap = (degrees) => fixed(((degrees % 360) + 360) % 360);

/**
 * A pointer event of a surface. drawn is each surface of the screen (run.js screen), and the node of a surface is the Model3d with a turn or the
 * Drawing with bind= that the surface draws. A down of a second pointer while a drag runs, a pointer of another surface, a place that is not a
 * number, and a move, an up, or a cancel of no drag of that surface and pointer change nothing (false).
 * - On the surface of a model, a down starts a drag at its x, a move or an up turns the model by DEGREES_PER_PIXEL for each pixel since the last
 *   event, and an up or a cancel ends the drag.
 * - On the surface of a drawing, a down in a tap region (taps=) whose value is not the bound value starts a tap, and a move in that region keeps
 *   it. An up in that region sets the bound value to the value of the region. A move out of it, an up in another place, and a cancel end the tap
 *   with no change. When regions overlap, the last one holds the point, as the last shape draws over the others.
 */
export function dragged(kit, drawn, { surfaceId, x, y, phase, pointer }) {
  const surface = drawn.find((one) => one.id === surfaceId), node = surface?.model, taps = surface?.taps, drag = kit.state._drag ?? IDLE;
  if (!node || !Number.isFinite(x) || !Number.isFinite(y)) return false;
  const regionAt = (px, py) => taps?.findLast((tap) => px >= tap.x && px <= tap.x + tap.w && py >= tap.y && py <= tap.y + tap.h), region = regionAt(x, y);
  if (phase === "down") {
    if ((drag.surface && drag.pointer !== pointer) || (taps && (!region || region.value === node.props.value))) return false;
    kit.state._drag = { surface: surfaceId, pointer, x, y };
    return "";
  }
  if (!["move", "up", "cancel"].includes(phase) || drag.surface !== surfaceId || drag.pointer !== pointer) return false;
  if (taps) {
    const same = region === regionAt(drag.x, drag.y);
    if (phase === "move" && same) return false;
    kit.state._drag = IDLE;
    return phase === "up" && same ? kit.change(node, region.value) : "";
  }
  kit.state._drag = phase === "move" ? { ...drag, x, y } : IDLE;
  const from = Number.isFinite(node.props.value) ? node.props.value : 0;
  return phase === "cancel" ? "" : kit.change(node, wrap(fixed(from + (x - drag.x) * DEGREES_PER_PIXEL)));
}
