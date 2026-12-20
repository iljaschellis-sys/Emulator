import { Controller, NES } from 'jsnes';
import type { GamepadMapping, KeyMapping, NesButtonName } from '../types/emulator';

export const NES_WIDTH = 256;
export const NES_HEIGHT = 240;
const NTSC_FRAME_MS = 1000 / 60.0988;

const BUTTON_CODE_MAP: Record<NesButtonName, number> = {
  A: Controller.BUTTON_A,
  B: Controller.BUTTON_B,
  SELECT: Controller.BUTTON_SELECT,
  START: Controller.BUTTON_START,
  UP: Controller.BUTTON_UP,
  DOWN: Controller.BUTTON_DOWN,
  LEFT: Controller.BUTTON_LEFT,
  RIGHT: Controller.BUTTON_RIGHT,
};

export interface NesEngineCallbacks {
  onFpsUpdate?: (fps: number) => void;
  onGamepadStatus?: (connectedName: string | null) => void;
}

/**
 * Low-latency Web Audio ring buffer fed directly by jsnes APU samples.
 */
class NesAudioOutput {
  private ctx: AudioContext | null = null;
  private processor: ScriptProcessorNode | null = null;
  private gainNode: GainNode | null = null;
  private readonly bufferSize = 8192;
  private leftRing = new Float32Array(8192);
  private rightRing = new Float32Array(8192);
  private writePtr = 0;
  private readPtr = 0;
  private lastL = 0;
  private lastR = 0;
  private enabled = true;
  private volume = 0.75;

  start() {
    if (this.ctx) {
      if (this.ctx.state === 'suspended') {
        void this.ctx.resume();
      }
      return;
    }

    const AudioCtx = window.AudioContext || (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext;
    if (!AudioCtx) return;

    this.ctx = new AudioCtx({ sampleRate: 44100 });
    this.gainNode = this.ctx.createGain();
    this.gainNode.gain.value = this.enabled ? this.volume : 0;

    // 1024 samples @ 44.1kHz ≈ 23ms latency, stable even on low-end TV browsers
    this.processor = this.ctx.createScriptProcessor(1024, 0, 2);
    this.processor.onaudioprocess = (event) => {
      const outL = event.outputBuffer.getChannelData(0);
      const outR = event.outputBuffer.getChannelData(1);
      const len = outL.length;

      for (let i = 0; i < len; i++) {
        if (this.readPtr !== this.writePtr) {
          this.lastL = this.leftRing[this.readPtr];
          this.lastR = this.rightRing[this.readPtr];
          outL[i] = this.lastL;
          outR[i] = this.lastR;
          this.readPtr = (this.readPtr + 1) & (this.bufferSize - 1);
        } else {
          // Soft exponential decay prevents popping on brief underruns
          this.lastL *= 0.96;
          this.lastR *= 0.96;
          outL[i] = this.lastL;
          outR[i] = this.lastR;
        }
      }
    };

    this.processor.connect(this.gainNode);
    this.gainNode.connect(this.ctx.destination);
  }

  pushSample(left: number, right: number) {
    if (!this.enabled) return;
    const nextWrite = (this.writePtr + 1) & (this.bufferSize - 1);
    if (nextWrite === this.readPtr) {
      // Advance readPtr slightly to avoid lag buildup
      this.readPtr = (this.readPtr + 1) & (this.bufferSize - 1);
    }
    this.leftRing[this.writePtr] = left;
    this.rightRing[this.writePtr] = right;
    this.writePtr = nextWrite;
  }

  setEnabled(enabled: boolean) {
    this.enabled = enabled;
    if (this.gainNode && this.ctx) {
      this.gainNode.gain.setTargetAtTime(enabled ? this.volume : 0, this.ctx.currentTime, 0.015);
    }
    if (!enabled) {
      this.readPtr = this.writePtr;
    }
  }

  setVolume(volume: number) {
    this.volume = Math.max(0, Math.min(1, volume));
    if (this.gainNode && this.ctx && this.enabled) {
      this.gainNode.gain.setTargetAtTime(this.volume, this.ctx.currentTime, 0.015);
    }
  }

  stop() {
    this.readPtr = this.writePtr;
    if (this.processor) {
      this.processor.disconnect();
      this.processor.onaudioprocess = null;
      this.processor = null;
    }
    if (this.gainNode) {
      this.gainNode.disconnect();
      this.gainNode = null;
    }
    if (this.ctx) {
      void this.ctx.close();
      this.ctx = null;
    }
  }
}

export class NesEmulatorEngine {
  private nes: NES;
  private audio = new NesAudioOutput();
  private canvas: HTMLCanvasElement | null = null;
  private ctx2d: CanvasRenderingContext2D | null = null;
  private imageData: ImageData | null = null;
  private buffer32: Uint32Array | null = null;
  private rafId: number | null = null;
  private running = false;
  private paused = false;
  private lastTime = 0;
  private accumulator = 0;
  private framesInSecond = 0;
  private fpsTimestamp = 0;
  private callbacks: NesEngineCallbacks;
  private gamepadPressed = new Set<NesButtonName>();
  private gamepadPressedP2 = new Set<NesButtonName>();
  private keyPressed = new Set<NesButtonName>();
  private keyMapping: KeyMapping;
  private gamepadMapping: GamepadMapping;
  private romBinaryString: string | null = null;

  constructor(
    keyMapping: KeyMapping,
    gamepadMapping: GamepadMapping,
    callbacks: NesEngineCallbacks = {}
  ) {
    this.keyMapping = keyMapping;
    this.gamepadMapping = gamepadMapping;
    this.callbacks = callbacks;

    this.nes = new NES({
      onFrame: (frameBuffer) => this.renderFrame(frameBuffer),
      onAudioSample: (left, right) => this.audio.pushSample(left, right),
      emulateSound: true,
      sampleRate: 44100,
    });
  }

  attachCanvas(canvas: HTMLCanvasElement) {
    this.canvas = canvas;
    this.canvas.width = NES_WIDTH;
    this.canvas.height = NES_HEIGHT;
    this.ctx2d = canvas.getContext('2d', { alpha: false });
    if (this.ctx2d) {
      this.imageData = this.ctx2d.createImageData(NES_WIDTH, NES_HEIGHT);
      this.buffer32 = new Uint32Array(this.imageData.data.buffer);
    }
  }

  updateMappings(keyMapping: KeyMapping, gamepadMapping: GamepadMapping) {
    this.keyMapping = keyMapping;
    this.gamepadMapping = gamepadMapping;
  }

  setAudioConfig(enabled: boolean, volume: number) {
    this.audio.setEnabled(enabled);
    this.audio.setVolume(volume);
  }

  loadRomBytes(bytes: Uint8Array) {
    let binary = '';
    const chunkSize = 0x8000;
    for (let i = 0; i < bytes.length; i += chunkSize) {
      const slice = bytes.subarray(i, i + chunkSize);
      binary += String.fromCharCode(...slice);
    }
    this.romBinaryString = binary;
    this.nes.loadROM(binary);
    this.audio.start();
    this.paused = false;
    this.startLoop();
  }

  reset() {
    if (!this.romBinaryString) return;
    this.nes.reset();
    if (this.paused) {
      this.paused = false;
    }
  }

  setPaused(paused: boolean) {
    this.paused = paused;
    if (!paused) {
      this.audio.start();
      this.lastTime = performance.now();
      this.accumulator = 0;
    }
  }

  isPaused(): boolean {
    return this.paused;
  }

  setButton(button: NesButtonName, pressed: boolean) {
    const code = BUTTON_CODE_MAP[button];
    if (pressed) {
      this.nes.buttonDown(1, code);
    } else {
      this.nes.buttonUp(1, code);
    }
  }

  handleKeyDown(code: string): boolean {
    if (this.paused) return false;
    for (const btn of Object.keys(this.keyMapping) as NesButtonName[]) {
      if (this.keyMapping[btn] === code) {
        if (!this.keyPressed.has(btn)) {
          this.keyPressed.add(btn);
          this.nes.buttonDown(1, BUTTON_CODE_MAP[btn]);
        }
        return true;
      }
    }
    return false;
  }

  handleKeyUp(code: string): boolean {
    for (const btn of Object.keys(this.keyMapping) as NesButtonName[]) {
      if (this.keyMapping[btn] === code) {
        this.keyPressed.delete(btn);
        if (!this.gamepadPressed.has(btn)) {
          this.nes.buttonUp(1, BUTTON_CODE_MAP[btn]);
        }
        return true;
      }
    }
    return false;
  }

  serializeState(): { stateJson: string; thumbnail: string } {
    const stateObj = this.nes.toJSON();
    const stateJson = JSON.stringify(stateObj);
    let thumbnail = '';
    if (this.canvas) {
      const thumbCanvas = document.createElement('canvas');
      thumbCanvas.width = 160;
      thumbCanvas.height = 150;
      const tCtx = thumbCanvas.getContext('2d');
      if (tCtx) {
        tCtx.imageSmoothingEnabled = false;
        tCtx.drawImage(this.canvas, 0, 0, 160, 150);
        thumbnail = thumbCanvas.toDataURL('image/png');
      }
    }
    return { stateJson, thumbnail };
  }

  loadState(stateJson: string) {
    const parsed = JSON.parse(stateJson) as Record<string, unknown>;
    this.nes.fromJSON(parsed);
    // Step one frame so canvas updates immediately even if paused
    this.nes.frame();
  }

  destroy() {
    this.running = false;
    if (this.rafId !== null) {
      cancelAnimationFrame(this.rafId);
      this.rafId = null;
    }
    this.audio.stop();
    this.keyPressed.clear();
    this.gamepadPressed.clear();
    this.gamepadPressedP2.clear();
  }

  private renderFrame(frameBuffer: number[] | Uint32Array) {
    if (!this.ctx2d || !this.imageData || !this.buffer32) return;
    const buf = this.buffer32;
    for (let i = 0; i < NES_WIDTH * NES_HEIGHT; i++) {
      buf[i] = 0xff000000 | frameBuffer[i];
    }
    this.ctx2d.putImageData(this.imageData, 0, 0);
  }

  private syncPadState(pad: Gamepad, playerNum: 1 | 2, pressedSet: Set<NesButtonName>) {
    const axisX = pad.axes[0] ?? 0;
    const axisY = pad.axes[1] ?? 0;

    const isBtnDown = (btn: NesButtonName): boolean => {
      const idx = this.gamepadMapping[btn];
      if (pad.buttons[idx]?.pressed) return true;
      if (btn === 'LEFT' && axisX < -0.45) return true;
      if (btn === 'RIGHT' && axisX > 0.45) return true;
      if (btn === 'UP' && axisY < -0.45) return true;
      if (btn === 'DOWN' && axisY > 0.45) return true;
      return false;
    };

    for (const btn of Object.keys(BUTTON_CODE_MAP) as NesButtonName[]) {
      const down = isBtnDown(btn);
      const wasDown = pressedSet.has(btn);
      if (down && !wasDown) {
        pressedSet.add(btn);
        this.nes.buttonDown(playerNum, BUTTON_CODE_MAP[btn]);
      } else if (!down && wasDown) {
        pressedSet.delete(btn);
        if (playerNum === 2 || !this.keyPressed.has(btn)) {
          this.nes.buttonUp(playerNum, BUTTON_CODE_MAP[btn]);
        }
      }
    }
  }

  private pollGamepad() {
    if (!navigator.getGamepads) return;
    const connected = Array.from(navigator.getGamepads()).filter(
      (p): p is Gamepad => Boolean(p && p.connected)
    );
    const pad1 = connected[0] ?? null;
    const pad2 = connected[1] ?? null;

    this.callbacks.onGamepadStatus?.(pad1 ? pad1.id : null);
    if (this.paused) return;

    if (pad1) {
      this.syncPadState(pad1, 1, this.gamepadPressed);
    } else if (this.gamepadPressed.size > 0) {
      for (const btn of this.gamepadPressed) {
        if (!this.keyPressed.has(btn)) {
          this.nes.buttonUp(1, BUTTON_CODE_MAP[btn]);
        }
      }
      this.gamepadPressed.clear();
    }

    if (pad2) {
      this.syncPadState(pad2, 2, this.gamepadPressedP2);
    } else if (this.gamepadPressedP2.size > 0) {
      for (const btn of this.gamepadPressedP2) {
        this.nes.buttonUp(2, BUTTON_CODE_MAP[btn]);
      }
      this.gamepadPressedP2.clear();
    }
  }

  private startLoop() {
    if (this.running) return;
    this.running = true;
    this.lastTime = performance.now();
    this.fpsTimestamp = this.lastTime;
    this.framesInSecond = 0;
    this.accumulator = 0;

    const tick = (now: number) => {
      if (!this.running) return;
      this.rafId = requestAnimationFrame(tick);

      this.pollGamepad();

      if (this.paused) {
        this.lastTime = now;
        return;
      }

      const delta = Math.min(now - this.lastTime, 100);
      this.lastTime = now;
      this.accumulator += delta;

      let steps = 0;
      while (this.accumulator >= NTSC_FRAME_MS && steps < 3) {
        this.nes.frame();
        this.accumulator -= NTSC_FRAME_MS;
        this.framesInSecond++;
        steps++;
      }

      if (now - this.fpsTimestamp >= 1000) {
        this.callbacks.onFpsUpdate?.(this.framesInSecond);
        this.framesInSecond = 0;
        this.fpsTimestamp = now;
      }
    };

    this.rafId = requestAnimationFrame(tick);
  }
}
