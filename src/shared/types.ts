// The vocabulary of the pipeline. Every layer speaks these types and nothing
// else — audio in, transcript events out, text events through processing.

/** 16 kHz mono PCM, the pipeline's only audio format. */
export interface AudioFrame {
  samples: Int16Array;
  /** Always 16000; carried so providers never have to assume. */
  sampleRate: 16000;
}

/** What an ASR provider emits. */
export interface TranscriptEvent {
  /** partial = may still change; final = committed, will not be revised. */
  kind: "partial" | "final";
  text: string;
}

/** What processing stages consume and produce. Same shape, refined text. */
export type TextEvent = TranscriptEvent;

/** Mic level buckets for the overlay waveform (0..1 × 9). */
export type LevelFrame = number[];

export type EngineId = "chrome" | "cf-whisper" | "cf-flux";

/** A user-authored one-tap AI chip. `prompt` is plain English; the runtime
 *  wraps it before sending (see textActions.ts). `id` is bare — the action
 *  catalog prefixes it with "custom-". */
export interface CustomAction {
  id: string;
  label: string;
  prompt: string;
}

/** How the result should sound. "none" leaves the wording untouched. */
export type ToneId = "none" | "professional" | "direct" | "confident";

/** A user-saved reusable text snippet (e.g. a prompt dictated into AI tools). */
export interface SavedPrompt {
  id: string;
  name: string;
  text: string;
}

export type S1Styling = "casual" | "semi-casual" | "semi-formal" | "formal";
export type S1Structure = "prose" | "lists";
export type S1Context = "general" | "email";
export type S1ExecutionMode = "in-browser" | "custom-endpoint";

export interface Settings {
  engine: EngineId;
  language: string;
  removeFillers: boolean;
  spokenPunctuation: boolean;
  aiPolish: boolean;
  polishProvider: "chrome" | "cloudflare" | "s1-mini";
  cfTextModel: string;
  s1ExecutionMode: S1ExecutionMode;
  s1GgufUrl: string;
  s1AutoUnloadMinutes: number;
  s1Endpoint: string;
  s1ApiKey: string;
  s1Model: string;
  s1Styling: S1Styling;
  s1Structure: S1Structure;
  s1Context: S1Context;
  customWords: string[];
  historyLimit: number;
  cfAccountId: string;
  cfApiToken: string;
  cfGateway: string;
  /** User-created one-tap chips, in creation order. */
  customActions: CustomAction[];
  /** Action ids (built-in or "custom-…") the user has hidden from the row. */
  hiddenActions: string[];
  /** Action ids in display order; ids not listed fall back to catalog order. */
  actionOrder: string[];
  /** Voice appended to toneable actions; "none" appends nothing. */
  tone: ToneId;
  /** User-saved text snippets, in creation order. */
  savedPrompts: SavedPrompt[];
}

export const DEFAULT_SETTINGS: Settings = {
  engine: "chrome",
  language: "en-US",
  removeFillers: true,
  spokenPunctuation: true,
  aiPolish: true,
  polishProvider: "chrome",
  cfTextModel: "@cf/meta/llama-3.3-70b-instruct-fp8-fast",
  s1ExecutionMode: "in-browser",
  s1GgufUrl:
    "https://huggingface.co/superwhisper/s1-mini-GGUF/resolve/main/s1-mini-Q4_K_M.gguf",
  s1AutoUnloadMinutes: 2,
  s1Endpoint: "http://localhost:11434/v1",
  s1ApiKey: "",
  s1Model: "superwhisper/s1-mini",
  s1Styling: "semi-formal",
  s1Structure: "prose",
  s1Context: "general",
  customWords: [],
  historyLimit: 25,
  cfAccountId: "",
  cfApiToken: "",
  cfGateway: "",
  customActions: [],
  hiddenActions: [],
  actionOrder: [],
  tone: "none",
  savedPrompts: [],
};

// ---------------------------------------------------------------------------
// Messages that cross extension-context boundaries. The typed pipeline lives
// inside the offscreen document; these are the only shapes that travel.

export type BackgroundMessage =
  | { target: "background"; type: "toggle" }
  | { target: "background"; type: "open-popout" }
  | { target: "background"; type: "copy-request"; text: string }
  | { target: "background"; type: "popout-state"; listening: boolean }
  | { target: "background"; type: "get-state" }
  | { target: "background"; type: "level"; levels: LevelFrame }
  | { target: "background"; type: "text"; event: TextEvent }
  | { target: "background"; type: "done"; transcript: string }
  | { target: "background"; type: "mic-denied" }
  | { target: "background"; type: "engine-error"; message: string };

export type OffscreenMessage =
  | { target: "offscreen"; type: "start"; settings: Settings; feedback?: boolean }
  | { target: "offscreen"; type: "stop" }
  | { target: "offscreen"; type: "copy"; text: string };

export type ContentMessage =
  | { type: "ping" }
  | { type: "overlay-show" }
  | { type: "overlay-processing" }
  | { type: "overlay-level"; levels: LevelFrame }
  | { type: "overlay-text"; committed: string; tentative: string }
  | { type: "overlay-error"; message: string }
  | { type: "overlay-hide" }
  | { type: "insert-text"; text: string };
