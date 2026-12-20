/**
 * Minimal 2-pass 6502 assembler and iNES 1.0 ROM builder.
 * Generates 100% genuine, legal, self-authored NES homebrew cartridges
 * that execute natively on any standard NES / jsnes / Libretro emulator.
 */

export interface PatchRef {
  offset: number;
  label: string;
  kind: 'abs' | 'rel';
}

export class Assembler6502 {
  private bytes: number[] = [];
  private labels = new Map<string, number>();
  private patches: PatchRef[] = [];
  private origin: number;

  constructor(origin = 0xc000) {
    this.origin = origin;
  }

  get pc(): number {
    return this.origin + this.bytes.length;
  }

  label(name: string): this {
    this.labels.set(name, this.pc);
    return this;
  }

  db(...vals: number[]): this {
    for (const v of vals) this.bytes.push(v & 0xff);
    return this;
  }

  private emit(op: number, ...args: number[]): this {
    this.bytes.push(op & 0xff, ...args.map((a) => a & 0xff));
    return this;
  }

  private emitAbsLabel(op: number, label: string): this {
    this.bytes.push(op & 0xff);
    this.patches.push({ offset: this.bytes.length, label, kind: 'abs' });
    this.bytes.push(0x00, 0x00);
    return this;
  }

  private emitRelLabel(op: number, label: string): this {
    this.bytes.push(op & 0xff);
    this.patches.push({ offset: this.bytes.length, label, kind: 'rel' });
    this.bytes.push(0x00);
    return this;
  }

  // Implied / Accumulator
  sei() { return this.emit(0x78); }
  cli() { return this.emit(0x58); }
  cld() { return this.emit(0xd8); }
  clc() { return this.emit(0x18); }
  sec() { return this.emit(0x38); }
  txs() { return this.emit(0x9a); }
  tax() { return this.emit(0xaa); }
  txa() { return this.emit(0x8a); }
  tay() { return this.emit(0xa8); }
  tya() { return this.emit(0x98); }
  inx() { return this.emit(0xe8); }
  dex() { return this.emit(0xca); }
  iny() { return this.emit(0xc8); }
  dey() { return this.emit(0x88); }
  aslA() { return this.emit(0x0a); }
  lsrA() { return this.emit(0x4a); }
  rolA() { return this.emit(0x2a); }
  pha() { return this.emit(0x48); }
  pla() { return this.emit(0x68); }
  rts() { return this.emit(0x60); }
  rti() { return this.emit(0x40); }
  nop() { return this.emit(0xea); }

  // Immediate
  ldaImm(v: number) { return this.emit(0xa9, v); }
  ldxImm(v: number) { return this.emit(0xa2, v); }
  ldyImm(v: number) { return this.emit(0xa0, v); }
  adcImm(v: number) { return this.emit(0x69, v); }
  sbcImm(v: number) { return this.emit(0xe9, v); }
  andImm(v: number) { return this.emit(0x29, v); }
  oraImm(v: number) { return this.emit(0x09, v); }
  eorImm(v: number) { return this.emit(0x49, v); }
  cmpImm(v: number) { return this.emit(0xc9, v); }
  cpxImm(v: number) { return this.emit(0xe0, v); }
  cpyImm(v: number) { return this.emit(0xc0, v); }

  // Zero Page
  ldaZp(a: number) { return this.emit(0xa5, a); }
  ldxZp(a: number) { return this.emit(0xa6, a); }
  ldyZp(a: number) { return this.emit(0xa4, a); }
  staZp(a: number) { return this.emit(0x85, a); }
  stxZp(a: number) { return this.emit(0x86, a); }
  styZp(a: number) { return this.emit(0x84, a); }
  incZp(a: number) { return this.emit(0xe6, a); }
  decZp(a: number) { return this.emit(0xc6, a); }
  adcZp(a: number) { return this.emit(0x65, a); }
  sbcZp(a: number) { return this.emit(0xe5, a); }
  cmpZp(a: number) { return this.emit(0xc5, a); }
  andZp(a: number) { return this.emit(0x25, a); }
  eorZp(a: number) { return this.emit(0x45, a); }
  rolZp(a: number) { return this.emit(0x26, a); }
  lsrZp(a: number) { return this.emit(0x46, a); }
  bitZp(a: number) { return this.emit(0x24, a); }

  // Absolute
  ldaAbs(a: number) { return this.emit(0xad, a & 0xff, (a >> 8) & 0xff); }
  ldaAbsX(a: number) { return this.emit(0xbd, a & 0xff, (a >> 8) & 0xff); }
  ldaAbsY(a: number) { return this.emit(0xb9, a & 0xff, (a >> 8) & 0xff); }
  staAbs(a: number) { return this.emit(0x8d, a & 0xff, (a >> 8) & 0xff); }
  staAbsX(a: number) { return this.emit(0x9d, a & 0xff, (a >> 8) & 0xff); }
  staAbsY(a: number) { return this.emit(0x99, a & 0xff, (a >> 8) & 0xff); }
  stxAbs(a: number) { return this.emit(0x8e, a & 0xff, (a >> 8) & 0xff); }
  styAbs(a: number) { return this.emit(0x8c, a & 0xff, (a >> 8) & 0xff); }
  bitAbs(a: number) { return this.emit(0x2c, a & 0xff, (a >> 8) & 0xff); }
  ldaLabelX(label: string) { return this.emitAbsLabel(0xbd, label); }
  ldaLabelY(label: string) { return this.emitAbsLabel(0xb9, label); }

  // Jumps & Calls
  jmp(label: string) { return this.emitAbsLabel(0x4c, label); }
  jsr(label: string) { return this.emitAbsLabel(0x20, label); }

  // Branches
  bpl(label: string) { return this.emitRelLabel(0x10, label); }
  bmi(label: string) { return this.emitRelLabel(0x30, label); }
  bne(label: string) { return this.emitRelLabel(0xd0, label); }
  beq(label: string) { return this.emitRelLabel(0xf0, label); }
  bcc(label: string) { return this.emitRelLabel(0x90, label); }
  bcs(label: string) { return this.emitRelLabel(0xb0, label); }

  compilePrg16k(nmiLabel: string, resetLabel: string, irqLabel: string): Uint8Array {
    const out = new Uint8Array(16384);
    for (let i = 0; i < this.bytes.length; i++) {
      out[i] = this.bytes[i];
    }

    for (const p of this.patches) {
      const target = this.labels.get(p.label);
      if (target === undefined) {
        throw new Error(`Unbekanntes 6502-Label: ${p.label}`);
      }
      if (p.kind === 'abs') {
        out[p.offset] = target & 0xff;
        out[p.offset + 1] = (target >> 8) & 0xff;
      } else {
        const nextPc = this.origin + p.offset + 1;
        const delta = target - nextPc;
        if (delta < -128 || delta > 127) {
          throw new Error(`6502 Branch außer Reichweite für ${p.label}: ${delta}`);
        }
        out[p.offset] = delta & 0xff;
      }
    }

    const setVec = (offset: number, label: string) => {
      const addr = this.labels.get(label);
      if (addr === undefined) throw new Error(`Fehlender Vektor: ${label}`);
      out[offset] = addr & 0xff;
      out[offset + 1] = (addr >> 8) & 0xff;
    };

    // Interrupt vectors at $FFFA-$FFFF (offset 0x3FFA-0x3FFF in 16KB bank)
    setVec(0x3ffa, nmiLabel);
    setVec(0x3ffc, resetLabel);
    setVec(0x3ffe, irqLabel);

    return out;
  }
}

/**
 * Encodes an 8x8 ASCII pattern ('0'..'3') into 16-byte NES 2-bitplane CHR tile.
 */
export function encodeChrTile(rows: string[]): Uint8Array {
  const tile = new Uint8Array(16);
  for (let y = 0; y < 8; y++) {
    const row = rows[y] ?? '00000000';
    let plane0 = 0;
    let plane1 = 0;
    for (let x = 0; x < 8; x++) {
      const ch = row[x] ?? '0';
      const val = ch === '3' ? 3 : ch === '2' ? 2 : ch === '1' ? 1 : 0;
      const bit = 7 - x;
      if (val & 1) plane0 |= 1 << bit;
      if (val & 2) plane1 |= 1 << bit;
    }
    tile[y] = plane0;
    tile[y + 8] = plane1;
  }
  return tile;
}

/**
 * Packages PRG (16KB) and CHR (8KB) into a valid iNES 1.0 binary (.nes).
 */
export function buildInesRom(
  prg16k: Uint8Array,
  chr8k: Uint8Array,
  verticalMirroring = true
): Uint8Array {
  const header = new Uint8Array(16);
  header[0] = 0x4e; // N
  header[1] = 0x45; // E
  header[2] = 0x53; // S
  header[3] = 0x1a; // EOF
  header[4] = 1; // 1 x 16KB PRG-ROM
  header[5] = 1; // 1 x 8KB CHR-ROM
  header[6] = verticalMirroring ? 0x01 : 0x00; // Mapper 0 + Mirroring
  header[7] = 0x00;

  const rom = new Uint8Array(16 + prg16k.length + chr8k.length);
  rom.set(header, 0);
  rom.set(prg16k, 16);
  rom.set(chr8k, 16 + prg16k.length);
  return rom;
}
