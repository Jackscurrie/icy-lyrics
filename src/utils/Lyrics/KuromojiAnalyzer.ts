// deno-lint-ignore-file no-async-promise-executor no-explicit-any
import { RetrievePackage } from "../ImportPackage.ts";

let Analyzer: any;
export const init = async (): Promise<void> => {
  if (Analyzer !== undefined) {
    return;
  }

  await RetrievePackage("Kuromoji", "1.0.0", "js");
  if (typeof window === "undefined") {
    throw new Error("Kuromoji requires a browser window");
  }
  // The script registers the builder as it evaluates. A blocked or broken
  // module must not leave a 50ms polling loop running for the whole session.
  if (typeof (window as any).kuromoji?.builder !== "function") {
    throw new Error("Kuromoji could not initialize its dictionary builder.");
  }

  await new Promise<void>((resolve, reject) => {
    (window as any).kuromoji.builder({
      dicPath: "https://kuromoji.pkgs.spikerko.org",
    }).build((error: any, analyzer: any) => {
      if (error) {
        return reject(error);
      }

      Analyzer = analyzer;
      resolve();
    });
  });
};
export const parse = (text = ""): Promise<any> => {
  if (text.trim() === "" || Analyzer === undefined) {
    return Promise.resolve([]);
  }

  const result = Analyzer.tokenize(text) as any[];
  for (const token of result) {
    token.verbose = {
      word_id: token.word_id,
      word_type: token.word_type,
      word_position: token.word_position,
    };
    delete token.word_id;
    delete token.word_type;
    delete token.word_position;
  }

  return Promise.resolve(result);
};
