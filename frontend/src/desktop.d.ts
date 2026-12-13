interface DesktopStage {
  percent: number;
  label: string;
}

interface Window {
  heliuDesktop?: {
    login(request: { username: string; password: string; registering: boolean }): Promise<
      { ok: true; token: string; apiBase: string } | { ok: false; message: string }
    >;
    onProgress(listener: (stage: DesktopStage) => void): () => void;
  };
}
