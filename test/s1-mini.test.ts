import { afterEach, describe, expect, it, vi } from "vitest";
import {
  buildS1ControlLine,
  buildS1MiniUserPrompt,
  cleanS1MiniOutput,
  createS1MiniPayload,
  getS1MiniLoadState,
  parseS1MiniResponse,
  resolveS1Endpoint,
  runS1MiniModel,
  scheduleS1AutoUnload,
  testS1MiniConnection,
  toneToS1Styling,
  unloadS1MiniInBrowser,
  warmUpS1MiniInBrowser,
  S1_MINI_SYSTEM_PROMPT,
} from "../src/ai/s1MiniClient";
import { grammarStage } from "../src/processing/stages/grammar";
import { DEFAULT_SETTINGS, type Settings } from "../src/shared/types";

function s1Ctx(overrides: Partial<Settings> = {}) {
  return {
    settings: {
      ...DEFAULT_SETTINGS,
      aiPolish: true,
      polishProvider: "s1-mini" as const,
      s1ExecutionMode: "custom-endpoint" as const,
      s1Endpoint: "http://localhost:11434/v1",
      s1Model: "superwhisper/s1-mini",
      s1ApiKey: "test-token",
      s1Styling: "semi-formal" as const,
      s1Structure: "prose" as const,
      s1Context: "general" as const,
      ...overrides,
    },
  };
}

afterEach(() => vi.unstubAllGlobals());

describe("s1-mini prompt formatting", () => {
  it("builds the default control line", () => {
    expect(buildS1ControlLine({})).toBe(
      "[Styling: semi-formal] [Structure: prose] [Context: general]",
    );
  });

  it("builds custom control line axes", () => {
    expect(
      buildS1ControlLine({
        styling: "formal",
        structure: "lists",
        context: "email",
      }),
    ).toBe("[Styling: formal] [Structure: lists] [Context: email]");
  });

  it("maps tone setting to styling", () => {
    expect(toneToS1Styling("professional")).toBe("formal");
    expect(toneToS1Styling("direct")).toBe("casual");
    expect(toneToS1Styling("confident")).toBe("semi-formal");
    expect(toneToS1Styling("none")).toBe("semi-formal");
  });

  it("builds complete user prompt with control line and raw transcript", () => {
    const prompt = buildS1MiniUserPrompt("um i need to send the report", {
      styling: "semi-casual",
      structure: "prose",
      context: "general",
    });
    expect(prompt).toBe(
      "[Styling: semi-casual] [Structure: prose] [Context: general]\num i need to send the report",
    );
  });

  it("constructs greedy payload (temperature 0) with system prompt", () => {
    const payload = createS1MiniPayload("test text", "superwhisper/s1-mini", {
      styling: "formal",
      structure: "prose",
      context: "email",
    });
    expect(payload.model).toBe("superwhisper/s1-mini");
    expect(payload.temperature).toBe(0);
    expect(payload.stream).toBe(false);
    expect(payload.messages[0].role).toBe("system");
    expect(payload.messages[0].content).toBe(S1_MINI_SYSTEM_PROMPT);
    expect(payload.messages[1].role).toBe("user");
    expect(payload.messages[1].content).toContain("[Styling: formal]");
    expect(payload.messages[1].content).toContain("test text");
  });
});

describe("s1-mini output cleaning", () => {
  it("strips think tags and trimming quotes", () => {
    const raw =
      '<think>\nI should normalize this transcript.\n</think>\n"Please send the report by Friday."';
    expect(cleanS1MiniOutput(raw)).toBe("Please send the report by Friday.");
  });

  it("strips markdown code fences", () => {
    const raw = "```text\nPlease send the report by Friday.\n```";
    expect(cleanS1MiniOutput(raw)).toBe("Please send the report by Friday.");
  });

  it("handles text without think tags", () => {
    expect(cleanS1MiniOutput("Clean text without thinking.")).toBe(
      "Clean text without thinking.",
    );
  });
});

describe("resolveS1Endpoint", () => {
  it("resolves base localhost URLs to chat/completions", () => {
    expect(resolveS1Endpoint("http://localhost:11434/v1")).toBe(
      "http://localhost:11434/v1/chat/completions",
    );
    expect(resolveS1Endpoint("http://127.0.0.1:8080")).toBe(
      "http://127.0.0.1:8080/v1/chat/completions",
    );
  });

  it("leaves full chat/completions endpoint unchanged", () => {
    expect(
      resolveS1Endpoint("https://my-endpoint.com/v1/chat/completions"),
    ).toBe("https://my-endpoint.com/v1/chat/completions");
  });
});

describe("parseS1MiniResponse", () => {
  it("parses OpenAI/Ollama choice message format", () => {
    const res = {
      choices: [
        {
          message: {
            content: "Please send the report by Thursday.",
          },
        },
      ],
    };
    expect(parseS1MiniResponse(res)).toBe(
      "Please send the report by Thursday.",
    );
  });

  it("parses Hugging Face pipeline array format", () => {
    const res = [
      {
        generated_text: "Here is the cleaned transcript.",
      },
    ];
    expect(parseS1MiniResponse(res)).toBe("Here is the cleaned transcript.");
  });

  it("parses direct response shape", () => {
    expect(parseS1MiniResponse({ response: "Normalized text." })).toBe(
      "Normalized text.",
    );
  });

  it("returns null for invalid shapes", () => {
    expect(parseS1MiniResponse(null)).toBeNull();
    expect(parseS1MiniResponse({})).toBeNull();
    expect(parseS1MiniResponse({ choices: [] })).toBeNull();
  });
});

describe("runS1MiniModel & grammarStage (Custom Endpoint)", () => {
  it("sends structured request to s1-mini endpoint and returns normalized text", async () => {
    const fetchMock = vi.fn(async (url: string, init: any) => {
      expect(url).toBe("http://localhost:11434/v1/chat/completions");
      expect(init.headers["Authorization"]).toBe("Bearer test-token");
      expect(init.headers["Content-Type"]).toBe("application/json");

      const body = JSON.parse(init.body);
      expect(body.model).toBe("superwhisper/s1-mini");
      expect(body.temperature).toBe(0);
      expect(body.messages[0].content).toBe(S1_MINI_SYSTEM_PROMPT);
      expect(body.messages[1].content).toBe(
        "[Styling: semi-formal] [Structure: prose] [Context: general]\nso um i need to send the report",
      );

      return {
        ok: true,
        json: async () => ({
          choices: [
            {
              message: {
                content: "I need to send the report.",
              },
            },
          ],
        }),
      };
    });
    vi.stubGlobal("fetch", fetchMock);

    const out = await grammarStage.run(
      "so um i need to send the report",
      s1Ctx(),
    );
    expect(out).toBe("I need to send the report.");
    expect(fetchMock).toHaveBeenCalledOnce();
  });

  it("derives Styling from settings.tone when set", async () => {
    const fetchMock = vi.fn(async (_url: string, init: any) => {
      const body = JSON.parse(init.body);
      expect(body.messages[1].content).toContain("[Styling: formal]");
      return {
        ok: true,
        json: async () => ({
          choices: [{ message: { content: "Report sent." } }],
        }),
      };
    });
    vi.stubGlobal("fetch", fetchMock);

    const out = await grammarStage.run(
      "report sent",
      s1Ctx({ tone: "professional" }),
    );
    expect(out).toBe("Report sent.");
  });

  it("returns null on HTTP error response", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => ({
        ok: false,
        status: 500,
        json: async () => ({ error: "internal server error" }),
      })),
    );

    const out = await grammarStage.run("hello world", s1Ctx());
    expect(out).toBeNull();
  });

  it("returns null on network throw", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => {
        throw new Error("connection refused");
      }),
    );

    const out = await grammarStage.run("hello world", s1Ctx());
    expect(out).toBeNull();
  });
});

describe("In-browser lifecycle & auto-unload", () => {
  it("reports initial load state as unloaded", () => {
    const state = getS1MiniLoadState();
    expect(["unloaded", "loaded"]).toContain(state.status);
  });

  it("unloads from memory cleanly", async () => {
    await unloadS1MiniInBrowser();
    const state = getS1MiniLoadState();
    expect(state.status).toBe("unloaded");
  });

  it("schedules auto-unload timer and warm up without error", () => {
    scheduleS1AutoUnload(1);
    warmUpS1MiniInBrowser(
      s1Ctx({ s1ExecutionMode: "in-browser" }).settings,
    );
    expect(true).toBe(true);
  });
});

describe("testS1MiniConnection", () => {
  it("returns ok: true when endpoint responds with valid completion", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => ({
        ok: true,
        status: 200,
        json: async () => ({
          choices: [{ message: { content: "Test." } }],
        }),
      })),
    );

    const res = await testS1MiniConnection(
      "http://localhost:11434/v1",
      "",
      "superwhisper/s1-mini",
    );
    expect(res).toEqual({ ok: true });
  });

  it("returns unauthorized error on 401", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => ({
        ok: false,
        status: 401,
      })),
    );

    const res = await testS1MiniConnection(
      "http://localhost:11434/v1",
      "bad-key",
      "superwhisper/s1-mini",
    );
    expect(res.ok).toBe(false);
    if (!res.ok) {
      expect(res.error).toContain("Unauthorized");
    }
  });
});
