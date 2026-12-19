import { describe, expect, it } from "vitest";
import { shouldReplaceSpotifyControl } from "../src/utils/SpotifyControlReplacement.ts";

describe("native playbar control replacement", () => {
  it("keeps the mini-player slot clear and replaces native fullscreen", () => {
    expect(shouldReplaceSpotifyControl("fullscreen-mode-button")).toBe(true);
    expect(shouldReplaceSpotifyControl("pip-toggle-button")).toBe(true);
  });

  it.each([
    undefined, "queue-button", "lyrics-button", "control-button-playpause",
    "volume-bar-toggle-mute-button", "connect-device-button", "theme-control",
  ])("does not hide unrelated %s controls, even if they use control-button", (testId) => {
    expect(shouldReplaceSpotifyControl(testId)).toBe(false);
  });
});
