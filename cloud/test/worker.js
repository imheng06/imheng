// Nothing here is part of the product. The stand-in gives fixed answers, so tests see exactly what the app does with them.
import app, { Workspace as Real } from "../src/worker.js";

const PICTURE = "# Pancakes\n\n## Ingredients\n\n- 200 g flour\n- 2 eggs\n- 300 ml milk\n\n## Steps\n\n1. Mix everything.\n2. Bake in a hot pan.\n\n- [ ] Buy eggs";
const MEETING = "## Summary\n\nThe team talked about the launch.\n\n## Key points\n\n- The page is ready.\n\n## Action items\n\n- [ ] Dara sends the price list by Friday\n- [ ] Call the printer\n\n## Open questions\n\n- Who pays for the ads?";

const AI = {
  async run(model, { messages, max_tokens }) {
    const system = messages[0].content, last = messages.at(-1).content, q = typeof last === "string" ? last : last[0].text;
    if (q.includes("FAIL-LIMIT")) throw new Error("4006: you have used up your daily free allocation of 10,000 neurons, please upgrade to Cloudflare's Workers Paid plan");
    if (q.includes("FAIL-BUSY")) throw new Error("3040: Capacity temporarily exceeded, please try again.");
    let content;
    if (q.includes("ECHO")) content = JSON.stringify({ model, messages, max_tokens });
    else if (system.startsWith("You help to search")) content = q.replace(/[?.,!]/g, "").split(/\s+/).join(", ");
    else if (system.startsWith("Turn the picture")) content = PICTURE;
    else if (system.startsWith("Below is what was said")) content = MEETING;
    else { const n = [...last.matchAll(/^\[(\d+)\] (.*) · /gm)]; content = `This is a test answer. I got ${n.length} notes.\n\n` + n.slice(0, 3).map((x) => `- **${x[2]}** [${x[1]}]`).join("\n"); }
    return { choices: [{ message: { content }, finish_reason: q.includes("CUT") ? "length" : "stop" }], usage: { neurons: q.includes("COSTLY") ? 9_999.5 : 2.5 } };
  },
};

export class Workspace extends Real { constructor(ctx, env) { super(ctx, { ...env, AI: env.NO_AI ? undefined : AI }); } }
export default app;
