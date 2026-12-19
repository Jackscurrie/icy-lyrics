/** Keep the mini-player slot clear beside Icy's fullscreen button. */
export function shouldReplaceSpotifyControl(testId: string | undefined): boolean {
  return testId === "fullscreen-mode-button" || testId === "pip-toggle-button";
}
