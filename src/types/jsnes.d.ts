declare module 'jsnes' {
  export const Controller: {
    BUTTON_A: number;
    BUTTON_B: number;
    BUTTON_SELECT: number;
    BUTTON_START: number;
    BUTTON_UP: number;
    BUTTON_DOWN: number;
    BUTTON_LEFT: number;
    BUTTON_RIGHT: number;
  };

  export interface NESOptions {
    onFrame?: (frameBuffer: number[] | Uint32Array) => void;
    onAudioSample?: (left: number, right: number) => void;
    onStatusUpdate?: (status: string) => void;
    emulateSound?: boolean;
    sampleRate?: number;
  }

  export class NES {
    constructor(opts?: NESOptions);
    loadROM(romData: string): void;
    frame(): void;
    reset(): void;
    buttonDown(controller: number, button: number): void;
    buttonUp(controller: number, button: number): void;
    toJSON(): Record<string, unknown>;
    fromJSON(state: Record<string, unknown>): void;
    getFPS(): number;
  }
}
