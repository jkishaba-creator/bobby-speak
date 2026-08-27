// Client, in-browser WebAssembly runner, and prompt formatter for
// superwhisper/s1-mini — a dedicated 0.6B text-normalization model fine-tuned
// for speech-to-text post-processing.
//
// Model card & spec: https://huggingface.co/superwhisper/s1-mini
//
// Supports two execution modes:
//   1. "in-browser" — runs 100% on-device inside the browser/extension via
//      WebAssembly (@wllama/wllama) loading superwhisper/s1-mini-GGUF directly
//      from Hugging Face into cache with lazy loading and auto-unloading.
//   2. "custom-endpoint" — connects to a local runner (Ollama, llama.cpp,
//      LM Studio) or a remote OpenAI/HuggingFace-compatible endpoint.

import type {
  S1Context,
  S1Structure,
  S1Styling,
  Settings,
  ToneId,
} from "../shared/types";
import { acceptPolish } from "../processing/stages/grammar";

export const S1_MINI_SYSTEM_PROMPT =
  "You are a text normalizer for speech-to-text transcripts. The input begins " +
  "with a control line specifying the styling, structure, and context settings; " +
  "clean the transcript to match those settings and output only the cleaned text.";

export const DEFAULT_S1_GGUF_URL =
  "https://huggingface.co/superwhisper/s1-mini-GGUF/resolve/main/s1-mini-Q4_K_M.gguf";

export const WLLAMA_WASM_PATHS = {
  default:
    "https://cdn.jsdelivr.net/npm/@wllama/wllama@3.6.0/esm/wasm/single-thread/wllama.wasm",
  "single-thread/wllama.wasm":
    "https://cdn.jsdelivr.net/npm/@wllama/wllama@3.6.0/esm/wasm/single-thread/wllama.wasm",
  "multi-thread/wllama.wasm":
    "https://cdn.jsdelivr.net/npm/@wllama/wllama@3.6.0/esm/wasm/multi-thread/wllama.wasm",
};

export interface S1ControlOptions {
  styling?: S1Styling;
  structure?: S1Structure;
  context?: S1Context;
}

/** Map Bobby Speak's tone picker to s1-mini's Styling axis. */
export function toneToS1Styling(tone: ToneId): S1Styling {
  switch (tone) {
    case "professional":
      return "formal";
    case "direct":
      return "casual";
    case "confident":
      return "semi-formal";
    case "none":
    default:
      return "semi-formal";
  }
}

/** Format the s1-mini steering control line. */
export function buildS1ControlLine(opts: S1ControlOptions): string {
  const styling = opts.styling ?? "semi-formal";
  const structure = opts.structure ?? "prose";
  const context = opts.context ?? "general";
  return `[Styling: ${styling}] [Structure: ${structure}] [Context: ${context}]`;
}

/** Build the complete user prompt with control line and raw transcript. */
export function buildS1MiniUserPrompt(
  text: string,
  opts: S1ControlOptions = {},
): string {
  const control = buildS1ControlLine(opts);
  return `${control}\n${text.trim()}`;
}

/** Strip thinking blocks, markdown code fences, and wrapping quotes. */
export function cleanS1MiniOutput(raw: string): string {
  let cleaned = raw.replace(/<think>[\s\S]*?<\/think>/gi, "").trim();
  if (cleaned.startsWith("```") && cleaned.endsWith("```")) {
    cleaned = cleaned
      .replace(/^```[a-zA-Z]*\n?/, "")
      .replace(/\n?```$/, "")
      .trim();
  }
  return cleaned.replace(/^["“]|["”]$/g, "").trim();
}

/**
 * Normalize an OpenAI-compatible / local runner endpoint URL.
 * e.g. "http://localhost:11434/v1" -> "http://localhost:11434/v1/chat/completions"
 */
export function resolveS1Endpoint(endpoint: string): string {
  let url = (endpoint || "http://localhost:11434/v1").trim();
  if (!url.startsWith("http://") && !url.startsWith("https://")) {
    url = "http://" + url;
  }
  url = url.replace(/\/+$/, "");

  if (url.endsWith("/chat/completions")) {
    return url;
  }
  if (url.endsWith("/v1")) {
    return `${url}/chat/completions`;
  }
  if (/:\d+$/.test(url) || /^https?:\/\/[^/]+$/.test(url)) {
    return `${url}/v1/chat/completions`;
  }
  return `${url}/chat/completions`;
}

export interface S1MiniRequestPayload {
  model: string;
  messages: Array<{ role: "system" | "user" | "assistant"; content: string }>;
  temperature: number;
  stream: boolean;
}

export function createS1MiniPayload(
  text: string,
  model: string,
  opts: S1ControlOptions,
): S1MiniRequestPayload {
  return {
    model: model || "superwhisper/s1-mini",
    messages: [
      { role: "system", content: S1_MINI_SYSTEM_PROMPT },
      { role: "user", content: buildS1MiniUserPrompt(text, opts) },
    ],
    temperature: 0,
    stream: false,
  };
}

/**
 * Extract normalized text from various model server response shapes (OpenAI,
 * Ollama, vLLM, HuggingFace inference).
 */
export function parseS1MiniResponse(json: unknown): string | null {
  if (!json || typeof json !== "object") return null;

  const obj = json as Record<string, unknown>;

  if (Array.isArray(obj.choices) && obj.choices.length > 0) {
    const first = obj.choices[0] as Record<string, unknown> | undefined;
    const msg = first?.message as Record<string, unknown> | undefined;
    if (typeof msg?.content === "string") {
      return cleanS1MiniOutput(msg.content);
    }
    if (typeof first?.text === "string") {
      return cleanS1MiniOutput(first.text);
    }
  }

  if (Array.isArray(json) && json.length > 0) {
    const first = json[0] as Record<string, unknown> | undefined;
    if (typeof first?.generated_text === "string") {
      return cleanS1MiniOutput(first.generated_text);
    }
  }

  if (typeof obj.response === "string") {
    return cleanS1MiniOutput(obj.response);
  }
  if (typeof obj.generated_text === "string") {
    return cleanS1MiniOutput(obj.generated_text);
  }

  return null;
}

// ---------------------------------------------------------------------------
// In-browser Wllama Engine (lazy load, inference, and auto-unloading)

interface WllamaInstance {
  loadModelFromUrl(
    url: string,
    options?: {
      progressCallback?: (opts: { loaded: number; total: number }) => void;
    },
  ): Promise<void>;
  createChatCompletion(params: {
    messages: Array<{ role: "system" | "user" | "assistant"; content: string }>;
    temperature?: number;
  }): Promise<{ choices: Array<{ message: { content: string } }> }>;
  exit(): Promise<void>;
  isModelLoaded(): boolean;
}

export type S1LoadState =
  | { status: "unloaded"; message: string }
  | { status: "downloading"; progress: number; message: string }
  | { status: "loaded"; message: string }
  | { status: "error"; message: string };

let inMemoryWllama: WllamaInstance | null = null;
let activeLoadingPromise: Promise<WllamaInstance | null> | null = null;
let autoUnloadTimer: ReturnType<typeof setTimeout> | null = null;
let currentLoadState: S1LoadState = {
  status: "unloaded",
  message: "Model not loaded in memory",
};

export function getS1MiniLoadState(): S1LoadState {
  return currentLoadState;
}

/** Reset idle timer to unload model from memory if inactive. */
export function scheduleS1AutoUnload(minutes = 2): void {
  if (autoUnloadTimer) {
    clearTimeout(autoUnloadTimer);
    autoUnloadTimer = null;
  }
  if (minutes <= 0) return;

  autoUnloadTimer = setTimeout(() => {
    void unloadS1MiniInBrowser();
  }, minutes * 60 * 1000);
}

/** Unload s1-mini from browser memory. */
export async function unloadS1MiniInBrowser(): Promise<void> {
  if (autoUnloadTimer) {
    clearTimeout(autoUnloadTimer);
    autoUnloadTimer = null;
  }
  if (inMemoryWllama) {
    try {
      await inMemoryWllama.exit();
    } catch {
      // Ignore unload errors
    }
    inMemoryWllama = null;
  }
  activeLoadingPromise = null;
  currentLoadState = {
    status: "unloaded",
    message: "Model unloaded from memory",
  };
}

/** Lazy-load the in-browser model. */
export async function ensureS1MiniInBrowser(
  settings: Settings,
  onProgress?: (progress: number) => void,
): Promise<WllamaInstance | null> {
  if (inMemoryWllama && inMemoryWllama.isModelLoaded()) {
    currentLoadState = { status: "loaded", message: "Loaded in memory" };
    scheduleS1AutoUnload(settings.s1AutoUnloadMinutes ?? 2);
    return inMemoryWllama;
  }

  if (activeLoadingPromise) {
    return activeLoadingPromise;
  }

  activeLoadingPromise = (async () => {
    try {
      currentLoadState = {
        status: "downloading",
        progress: 0,
        message: "Initializing WASM engine…",
      };

      // Dynamic import to keep main bundle tiny
      const wllamaModule = await import("@wllama/wllama/esm/index.js");
      const WllamaClass = wllamaModule.Wllama;

      const wllama = new WllamaClass(WLLAMA_WASM_PATHS, {
        suppressNativeLog: true,
        allowOffline: true,
      }) as unknown as WllamaInstance;

      const modelUrl = settings.s1GgufUrl || DEFAULT_S1_GGUF_URL;

      await wllama.loadModelFromUrl(modelUrl, {
        progressCallback: ({ loaded, total }) => {
          const percent = total > 0 ? Math.round((loaded / total) * 100) : 0;
          currentLoadState = {
            status: "downloading",
            progress: percent,
            message: `Loading model (${percent}%)…`,
          };
          onProgress?.(percent);
        },
      });

      inMemoryWllama = wllama;
      currentLoadState = { status: "loaded", message: "Ready in memory" };
      scheduleS1AutoUnload(settings.s1AutoUnloadMinutes ?? 2);
      return inMemoryWllama;
    } catch (err) {
      currentLoadState = {
        status: "error",
        message: (err as Error)?.message ?? "Failed to load in-browser model",
      };
      inMemoryWllama = null;
      return null;
    } finally {
      activeLoadingPromise = null;
    }
  })();

  return activeLoadingPromise;
}

/** Warm up in-browser model during speech. */
export function warmUpS1MiniInBrowser(settings: Settings): void {
  if (
    settings.aiPolish !== false &&
    settings.polishProvider === "s1-mini" &&
    settings.s1ExecutionMode === "in-browser"
  ) {
    void ensureS1MiniInBrowser(settings).catch(() => {});
  }
}

/** Run in-browser WebAssembly text normalization. */
async function runS1MiniInBrowser(
  text: string,
  settings: Settings,
): Promise<string | null> {
  const instance = await ensureS1MiniInBrowser(settings);
  if (!instance) return null;

  const styling =
    settings.tone && settings.tone !== "none"
      ? toneToS1Styling(settings.tone)
      : settings.s1Styling || "semi-formal";
  const structure = settings.s1Structure || "prose";
  const context = settings.s1Context || "general";

  const payload = createS1MiniPayload(text, "s1-mini", {
    styling,
    structure,
    context,
  });

  try {
    const res = await instance.createChatCompletion({
      messages: payload.messages,
      temperature: 0,
    });

    scheduleS1AutoUnload(settings.s1AutoUnloadMinutes ?? 2);

    const raw = res?.choices?.[0]?.message?.content ?? "";
    const clean = cleanS1MiniOutput(raw);
    return acceptPolish(clean, text);
  } catch {
    return null;
  }
}

// ---------------------------------------------------------------------------
// Custom Endpoint Runner

async function runS1MiniCustomEndpoint(
  text: string,
  settings: Settings,
  signal?: AbortSignal,
): Promise<string | null> {
  const endpoint = resolveS1Endpoint(settings.s1Endpoint);
  const model = settings.s1Model || "superwhisper/s1-mini";
  const styling =
    settings.tone && settings.tone !== "none"
      ? toneToS1Styling(settings.tone)
      : settings.s1Styling || "semi-formal";
  const structure = settings.s1Structure || "prose";
  const context = settings.s1Context || "general";

  const payload = createS1MiniPayload(text, model, {
    styling,
    structure,
    context,
  });

  const headers: Record<string, string> = {
    "Content-Type": "application/json",
  };
  if (settings.s1ApiKey?.trim()) {
    headers["Authorization"] = `Bearer ${settings.s1ApiKey.trim()}`;
  }

  const res = await fetch(endpoint, {
    method: "POST",
    headers,
    body: JSON.stringify(payload),
    signal,
  });

  if (!res.ok) {
    return null;
  }

  const json: unknown = await res.json();
  const rawText = parseS1MiniResponse(json);
  if (!rawText) return null;

  return acceptPolish(rawText, text);
}

// ---------------------------------------------------------------------------
// Unified entrypoint

/** Run text normalization through superwhisper/s1-mini. */
export async function runS1MiniModel(
  text: string,
  settings: Settings,
  signal?: AbortSignal,
): Promise<string | null> {
  if (settings.s1ExecutionMode === "in-browser") {
    return runS1MiniInBrowser(text, settings);
  }
  return runS1MiniCustomEndpoint(text, settings, signal);
}

/** Test endpoint connection and availability. */
export async function testS1MiniConnection(
  endpoint: string,
  apiKey: string,
  model: string,
): Promise<{ ok: true } | { ok: false; error: string }> {
  try {
    const resolvedUrl = resolveS1Endpoint(endpoint);
    const headers: Record<string, string> = {
      "Content-Type": "application/json",
    };
    if (apiKey?.trim()) {
      headers["Authorization"] = `Bearer ${apiKey.trim()}`;
    }

    const payload = createS1MiniPayload("test", model || "superwhisper/s1-mini", {
      styling: "semi-formal",
      structure: "prose",
      context: "general",
    });

    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 6000);

    try {
      const res = await fetch(resolvedUrl, {
        method: "POST",
        headers,
        body: JSON.stringify(payload),
        signal: controller.signal,
      });

      if (res.status === 401 || res.status === 403) {
        return { ok: false, error: "Unauthorized — check API key" };
      }
      if (!res.ok) {
        return { ok: false, error: `Endpoint returned HTTP ${res.status}` };
      }
      const json: unknown = await res.json();
      const parsed = parseS1MiniResponse(json);
      if (parsed !== null) {
        return { ok: true };
      }
      return { ok: false, error: "Unexpected response format from model server" };
    } finally {
      clearTimeout(timer);
    }
  } catch (err) {
    const message = (err as Error)?.message ?? "Connection failed";
    return { ok: false, error: message };
  }
}
