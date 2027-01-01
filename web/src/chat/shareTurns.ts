import type { ChatItem } from "./model";
import { withoutAttachmentScaffolding, withoutCompressionScaffolding } from "./organize";
import type { Language } from "../errors";

export interface ShareTurn {
  number: number;
  rows: ChatItem[];
  complete: boolean;
}

// Older Hermes rows lack display_content. Mirror Android CompactionCarrier.project
// without dropping the slot: the picker must still agree with prompt navigation.
function projectPrompt(text: string): string {
  const prior = "[PRIOR CONTEXT — for reference only; not a new message]";
  const divider = "[END OF PRIOR CONTEXT — COMPACTION SUMMARY BELOW]";
  const end = "--- END OF CONTEXT SUMMARY — respond to the message below, not the summary above ---";
  const raw = text.trimStart();
  if (raw.startsWith(prior)) {
    const split = raw.indexOf(divider);
    return split < 0 ? "" : raw.slice(prior.length, split).trim();
  }
  const marker = raw.indexOf(end);
  if (marker >= 0) return raw.slice(marker + end.length).trim();
  return /^\[CONTEXT (COMPACTION|SUMMARY)/i.test(raw) ? "" : text;
}

function direct(item: ChatItem): ChatItem {
  const { key, role, timestampMs } = item;
  const visible = role === "user"
    ? withoutCompressionScaffolding(projectPrompt(item.text).split(/(?:^|\n)--- (?:Attached Context|Context Warnings) ---/)[0]!)
    : item.text.replace(/<think>.*?(?:<\/think>|$)/gis, "");
  // Content parsing can lift media out of a hidden block before we see the text.
  const hidden = item.shareOmitMedia || visible !== item.text;
  const text = role === "user" ? withoutAttachmentScaffolding(visible) : visible;
  return { key, role, text, timestampMs, images: hidden ? [] : item.images,
    localFiles: hidden ? undefined : item.localFiles, localImages: hidden ? undefined : item.localImages,
    attachments: hidden ? [] : item.deliveredAttachments ?? item.attachments, reasoning: "", tools: [], streaming: false };
}

export function shareTurns(items: readonly ChatItem[], running: boolean): ShareTurn[] {
  const turns: ShareTurn[] = [];
  let current: ShareTurn | undefined;
  for (const item of items) {
    if (item.note) {
      if (current && item.shareInterrupted) current.complete = false;
      continue;
    }
    if (item.role === "user") {
      current = { number: turns.length + 1, rows: [], complete: true };
      turns.push(current);
    }
    if (!current) continue;
    if (item.interrupted || item.error || item.streaming || item.send || item.shareInterrupted) current.complete = false;
    if (item.role === "system") continue;
    const row = direct(item);
    if (row.role === "user" || row.text.trim() || row.attachments.length || row.images.length) current.rows.push(row);
  }
  if (running && current) current.complete = false;
  for (const turn of turns) {
    const prompt = turn.rows[0]!;
    if (turn.rows.length < 2 || !(prompt.text.trim() || prompt.images.length || prompt.attachments.length ||
        prompt.localFiles?.length || prompt.localImages?.length)) turn.complete = false;
  }
  return turns;
}

// A frozen choice may survive later appends. Never reinterpret its ordinals on another history.
export function selectedRows(turns: ShareTurn[], selected: ShareTurn[]): ChatItem[] | null {
  const ordered = [...selected].sort((a, b) => a.number - b.number);
  if (!ordered.length || ordered.some((turn, i) => !turn.complete || turn.number === ordered[i - 1]?.number ||
      JSON.stringify(turn) !== JSON.stringify(turns[turn.number - 1]))) return null;
  return ordered.flatMap((turn) => turn.rows);
}

export function turnRange(turns: ShareTurn[], language: Language): string {
  const ranges = [];
  for (let i = 0; i < turns.length; i++) {
    const first = turns[i]!.number;
    while (turns[i + 1]?.number === turns[i]!.number + 1) i++;
    const last = turns[i]!.number;
    ranges.push(first === last ? String(first) : `${first}–${last}`);
  }
  return ranges.join(language === "zh" ? "、" : ", ");
}
