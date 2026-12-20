import { Assembler6502, buildInesRom, encodeChrTile } from './nes6502Assembler';

export interface HomebrewCartridgeSpec {
  fileName: string;
  title: string;
  description: string;
  coverVariant: 'starfield' | 'citadel';
  build: () => Uint8Array;
}

function writeTile(chr: Uint8Array, tileIndex: number, rows: string[]) {
  const encoded = encodeChrTile(rows);
  chr.set(encoded, tileIndex * 16);
}

/**
 * Generates shared pixel digits (0-9) at tile indices 0x30..0x39
 */
function populateDigits(chr: Uint8Array) {
  const digits: Record<number, string[]> = {
    0: ['01111100', '11000110', '11001110', '11010110', '11100110', '11000110', '01111100', '00000000'],
    1: ['00110000', '01110000', '00110000', '00110000', '00110000', '00110000', '01111100', '00000000'],
    2: ['01111100', '11000110', '00000110', '00111100', '01100000', '11000000', '11111110', '00000000'],
    3: ['01111100', '11000110', '00000110', '00111100', '00000110', '11000110', '01111100', '00000000'],
    4: ['00011100', '00111100', '01101100', '11001100', '11111110', '00001100', '00001100', '00000000'],
    5: ['11111110', '11000000', '11111100', '00000110', '00000110', '11000110', '01111100', '00000000'],
    6: ['01111100', '11000000', '11111100', '11000110', '11000110', '11000110', '01111100', '00000000'],
    7: ['11111110', '00000110', '00001100', '00011000', '00110000', '00110000', '00110000', '00000000'],
    8: ['01111100', '11000110', '11000110', '01111100', '11000110', '11000110', '01111100', '00000000'],
    9: ['01111100', '11000110', '11000110', '01111110', '00000110', '00001100', '01111000', '00000000'],
  };
  for (let d = 0; d <= 9; d++) {
    writeTile(chr, 0x30 + d, digits[d]);
  }
}

/**
 * 1. STARFIELD 8-BIT (Original Legal Homebrew Action Shooter)
 * - Scrolling starfield & crimson terrain nametable
 * - D-Pad moves starfighter smoothly
 * - A fires plasma laser with NES APU Pulse-1 sweep SFX
 * - Hit drifting asteroids for score + NES APU Noise explosion SFX
 * - B cycles thruster/shield palette with Triangle chime
 * - START resets score & plays startup fanfare
 */
export function buildStarfieldHomebrewRom(): Uint8Array {
  const chr = new Uint8Array(8192);

  // Tile 0: empty space
  writeTile(chr, 0x00, [
    '00000000', '00000000', '00000000', '00000000',
    '00000000', '00000000', '00000000', '00000000',
  ]);
  // Tile 1: faint star
  writeTile(chr, 0x01, [
    '00000000', '00000000', '00010000', '00000000',
    '00000000', '00000000', '00000000', '00000000',
  ]);
  // Tile 2: bright cross star
  writeTile(chr, 0x02, [
    '00000000', '00002000', '00023200', '00002000',
    '00000000', '00000000', '00000000', '00000000',
  ]);
  // Tile 3: distant planet
  writeTile(chr, 0x03, [
    '00011000', '00122100', '01232210', '01222110',
    '01121110', '00111100', '00011000', '00000000',
  ]);
  // Tile 4: horizon ridge left
  writeTile(chr, 0x04, [
    '00000000', '00000000', '00000022', '00002221',
    '00222111', '22211111', '11111111', '11111111',
  ]);
  // Tile 5: horizon ridge right
  writeTile(chr, 0x05, [
    '00000000', '00000000', '22000000', '12220000',
    '11122200', '11111222', '11111111', '11111111',
  ]);
  // Tile 6: solid horizon ground
  writeTile(chr, 0x06, [
    '11111111', '12111121', '11111111', '11112111',
    '11111111', '21111111', '11111111', '11121111',
  ]);

  // Sprite tiles (in pattern table 0 too, PPUCTRL uses table 0 for both)
  // Tile 0x10: Ship Top-Left
  writeTile(chr, 0x10, [
    '00000000', '00110000', '00121000', '01122100',
    '01223310', '11233321', '12233332', '23333333',
  ]);
  // Tile 0x11: Ship Top-Right (nose)
  writeTile(chr, 0x11, [
    '00000000', '00000000', '00000000', '00000000',
    '11000000', '22110000', '33221100', '33332211',
  ]);
  // Tile 0x12: Ship Bottom-Left
  writeTile(chr, 0x12, [
    '23333333', '12233332', '11233321', '01223310',
    '01122100', '00121000', '00110000', '00000000',
  ]);
  // Tile 0x13: Ship Bottom-Right
  writeTile(chr, 0x13, [
    '33332211', '33221100', '22110000', '11000000',
    '00000000', '00000000', '00000000', '00000000',
  ]);
  // Tile 0x14: Plasma Laser
  writeTile(chr, 0x14, [
    '00000000', '00000000', '00222200', '23333332',
    '23333332', '00222200', '00000000', '00000000',
  ]);
  // Tile 0x15: Asteroid / Drone
  writeTile(chr, 0x15, [
    '00111100', '01222210', '12332121', '12322211',
    '12221221', '11222111', '01121110', '00111100',
  ]);
  // Tile 0x16: Explosion spark
  writeTile(chr, 0x16, [
    '20010002', '02030020', '00333300', '13322331',
    '00333300', '02030020', '20010002', '00000000',
  ]);

  populateDigits(chr);

  // Zero-page RAM variables
  const ZP_SCROLL = 0x00;
  const ZP_SHIP_X = 0x01;
  const ZP_SHIP_Y = 0x02;
  const ZP_PAD = 0x03;
  const ZP_PREV_PAD = 0x04;
  const ZP_LASER_X = 0x05;
  const ZP_LASER_Y = 0x06;
  const ZP_LASER_ON = 0x07;
  const ZP_ENEMY_X = 0x08;
  const ZP_ENEMY_Y = 0x09;
  const ZP_SCORE_LO = 0x0a;
  const ZP_SCORE_HI = 0x0b;
  const ZP_SHIP_ATTR = 0x0c;
  const ZP_EXPLODE_T = 0x0d;
  const ZP_EXPLODE_X = 0x0e;
  const ZP_EXPLODE_Y = 0x0f;
  const ZP_RNG = 0x10;
  const ZP_FRAME = 0x11;
  const ZP_TMP = 0x12;

  const asm = new Assembler6502(0xc000);

  asm.label('RESET')
    .sei()
    .cld()
    .ldxImm(0x40)
    .stxAbs(0x4017) // disable APU frame IRQ
    .ldxImm(0xff)
    .txs()
    .inx() // X = 0
    .stxAbs(0x2000) // disable NMI
    .stxAbs(0x2001) // disable rendering
    .stxAbs(0x4010); // disable DMC IRQs

  // Wait vblank 1
  asm.label('VBLANK1')
    .bitAbs(0x2002)
    .bpl('VBLANK1');

  // Clear RAM
  asm.ldxImm(0x00)
    .label('CLRMEM')
    .ldaImm(0x00)
    .staAbsX(0x0000)
    .staAbsX(0x0100)
    .staAbsX(0x0300)
    .staAbsX(0x0400)
    .ldaImm(0xfe)
    .staAbsX(0x0200) // hide OAM sprites
    .inx()
    .bne('CLRMEM');

  // Wait vblank 2
  asm.label('VBLANK2')
    .bitAbs(0x2002)
    .bpl('VBLANK2');

  // Load palettes at $3F00
  asm.ldaAbs(0x2002)
    .ldaImm(0x3f)
    .staAbs(0x2006)
    .ldaImm(0x00)
    .staAbs(0x2006)
    .ldxImm(0x00)
    .label('LOAD_PAL')
    .ldaLabelX('PALETTE_DATA')
    .staAbs(0x2007)
    .inx()
    .cpxImm(0x20)
    .bne('LOAD_PAL');

  // Fill Nametable 0 ($2000) with stars & crimson mountain horizon
  asm.ldaAbs(0x2002)
    .ldaImm(0x20)
    .staAbs(0x2006)
    .ldaImm(0x00)
    .staAbs(0x2006);

  // 26 rows of space (832 bytes = 3 * 256 + 64)
  asm.ldyImm(0x00)
    .label('NT_ROW_LOOP')
    .ldxImm(0x00)
    .label('NT_COL_LOOP')
    // Deterministic star hash: (Y*7 + X*13)
    .tya()
    .aslA()
    .aslA()
    .adcZp(ZP_RNG)
    .eorImm(0x5a)
    .staZp(ZP_RNG)
    .andImm(0x1f)
    .cmpImm(0x01)
    .beq('PUT_STAR1')
    .cmpImm(0x07)
    .beq('PUT_STAR2')
    .ldaImm(0x00)
    .jmp('WRITE_TILE')
    .label('PUT_STAR1')
    .ldaImm(0x01)
    .jmp('WRITE_TILE')
    .label('PUT_STAR2')
    .ldaImm(0x02)
    .label('WRITE_TILE')
    .staAbs(0x2007)
    .inx()
    .cpxImm(32)
    .bne('NT_COL_LOOP')
    .iny()
    .cpyImm(26)
    .bne('NT_ROW_LOOP');

  // Row 26: horizon ridges (alternating tile 4 and 5)
  asm.ldxImm(0x00)
    .label('RIDGE_LOOP')
    .txa()
    .andImm(0x01)
    .clc()
    .adcImm(0x04)
    .staAbs(0x2007)
    .inx()
    .cpxImm(32)
    .bne('RIDGE_LOOP');

  // Rows 27-29: solid ground (96 tiles)
  asm.ldxImm(96)
    .ldaImm(0x06)
    .label('GND_LOOP')
    .staAbs(0x2007)
    .dex()
    .bne('GND_LOOP');

  // Attribute table (64 bytes): top sky palette 0, bottom ground palette 1
  asm.ldxImm(48)
    .ldaImm(0x00)
    .label('ATTR_SKY')
    .staAbs(0x2007)
    .dex()
    .bne('ATTR_SKY')
    .ldxImm(16)
    .ldaImm(0x55)
    .label('ATTR_GND')
    .staAbs(0x2007)
    .dex()
    .bne('ATTR_GND');

  // Init game state
  asm.ldaImm(44)
    .staZp(ZP_SHIP_X)
    .ldaImm(104)
    .staZp(ZP_SHIP_Y)
    .ldaImm(230)
    .staZp(ZP_ENEMY_X)
    .ldaImm(96)
    .staZp(ZP_ENEMY_Y)
    .ldaImm(0x37)
    .staZp(ZP_RNG);

  // Enable APU channels (Pulse 1, Pulse 2, Triangle, Noise)
  asm.ldaImm(0x0f)
    .staAbs(0x4015);

  // Play crisp startup chime on Pulse 1
  asm.ldaImm(0x88)
    .staAbs(0x4000)
    .ldaImm(0x00)
    .staAbs(0x4001)
    .ldaImm(0x60)
    .staAbs(0x4002)
    .ldaImm(0x28)
    .staAbs(0x4003);

  // Enable NMI & rendering
  asm.ldaImm(0x80)
    .staAbs(0x2000)
    .ldaImm(0x1e)
    .staAbs(0x2001);

  asm.label('FOREVER')
    .jmp('FOREVER');

  // --- NMI Handler (60 Hz Game Loop) ---
  asm.label('NMI')
    // OAM DMA copy from $0200
    .ldaImm(0x00)
    .staAbs(0x2003)
    .ldaImm(0x02)
    .staAbs(0x4014)

    // Scroll starfield continuously
    .incZp(ZP_FRAME)
    .incZp(ZP_SCROLL)
    .ldaAbs(0x2002)
    .ldaZp(ZP_SCROLL)
    .staAbs(0x2005)
    .ldaImm(0x00)
    .staAbs(0x2005)

    // Save previous pad & read Controller 1 ($4016)
    .ldaZp(ZP_PAD)
    .staZp(ZP_PREV_PAD)
    .ldaImm(0x01)
    .staAbs(0x4016)
    .ldaImm(0x00)
    .staAbs(0x4016)
    .ldxImm(0x08)
    .label('READ_PAD_LOOP')
    .ldaAbs(0x4016)
    .lsrA()
    .rolZp(ZP_PAD)
    .dex()
    .bne('READ_PAD_LOOP');

  // Pad bit order after 8 shifts: bit7=A, bit6=B, bit5=Sel, bit4=Start, bit3=Up, bit2=Down, bit1=Left, bit0=Right
  // UP (bit 3 = 0x08)
  asm.ldaZp(ZP_PAD)
    .andImm(0x08)
    .beq('CHK_DOWN')
    .ldaZp(ZP_SHIP_Y)
    .cmpImm(26)
    .bcc('CHK_DOWN')
    .sec()
    .sbcImm(2)
    .staZp(ZP_SHIP_Y);

  // DOWN (bit 2 = 0x04)
  asm.label('CHK_DOWN')
    .ldaZp(ZP_PAD)
    .andImm(0x04)
    .beq('CHK_LEFT')
    .ldaZp(ZP_SHIP_Y)
    .cmpImm(182)
    .bcs('CHK_LEFT')
    .clc()
    .adcImm(2)
    .staZp(ZP_SHIP_Y);

  // LEFT (bit 1 = 0x02)
  asm.label('CHK_LEFT')
    .ldaZp(ZP_PAD)
    .andImm(0x02)
    .beq('CHK_RIGHT')
    .ldaZp(ZP_SHIP_X)
    .cmpImm(12)
    .bcc('CHK_RIGHT')
    .sec()
    .sbcImm(2)
    .staZp(ZP_SHIP_X);

  // RIGHT (bit 0 = 0x01)
  asm.label('CHK_RIGHT')
    .ldaZp(ZP_PAD)
    .andImm(0x01)
    .beq('CHK_A')
    .ldaZp(ZP_SHIP_X)
    .cmpImm(220)
    .bcs('CHK_A')
    .clc()
    .adcImm(2)
    .staZp(ZP_SHIP_X);

  // A button (bit 7 = 0x80) - Fire laser on press or when inactive
  asm.label('CHK_A')
    .ldaZp(ZP_PAD)
    .andImm(0x80)
    .beq('CHK_B')
    .ldaZp(ZP_LASER_ON)
    .bne('CHK_B')
    .ldaImm(1)
    .staZp(ZP_LASER_ON)
    .ldaZp(ZP_SHIP_X)
    .clc()
    .adcImm(14)
    .staZp(ZP_LASER_X)
    .ldaZp(ZP_SHIP_Y)
    .clc()
    .adcImm(4)
    .staZp(ZP_LASER_Y)
    // Laser SFX on APU Pulse 1 with sweep
    .ldaImm(0x8f)
    .staAbs(0x4000)
    .ldaImm(0x8c)
    .staAbs(0x4001)
    .ldaImm(0x48)
    .staAbs(0x4002)
    .ldaImm(0x18)
    .staAbs(0x4003);

  // B button (bit 6 = 0x40) - Cycle ship palette on rising edge
  asm.label('CHK_B')
    .ldaZp(ZP_PAD)
    .andImm(0x40)
    .beq('CHK_START')
    .ldaZp(ZP_PREV_PAD)
    .andImm(0x40)
    .bne('CHK_START')
    .ldaZp(ZP_SHIP_ATTR)
    .clc()
    .adcImm(1)
    .andImm(0x03)
    .staZp(ZP_SHIP_ATTR)
    // Triangle chime
    .ldaImm(0x8f)
    .staAbs(0x4008)
    .ldaImm(0x70)
    .staAbs(0x400a)
    .ldaImm(0x28)
    .staAbs(0x400b);

  // START (bit 4 = 0x10) - Reset score on rising edge
  asm.label('CHK_START')
    .ldaZp(ZP_PAD)
    .andImm(0x10)
    .beq('UPD_LASER')
    .ldaZp(ZP_PREV_PAD)
    .andImm(0x10)
    .bne('UPD_LASER')
    .ldaImm(0)
    .staZp(ZP_SCORE_LO)
    .staZp(ZP_SCORE_HI);

  // Update laser position
  asm.label('UPD_LASER')
    .ldaZp(ZP_LASER_ON)
    .beq('UPD_ENEMY')
    .ldaZp(ZP_LASER_X)
    .clc()
    .adcImm(6)
    .staZp(ZP_LASER_X)
    .cmpImm(244)
    .bcc('UPD_ENEMY')
    .ldaImm(0)
    .staZp(ZP_LASER_ON);

  // Move asteroid left
  asm.label('UPD_ENEMY')
    .ldaZp(ZP_ENEMY_X)
    .sec()
    .sbcImm(2)
    .staZp(ZP_ENEMY_X)
    .cmpImm(6)
    .bcs('CHK_HIT')
    // Respawn on right with pseudo-random Y
    .ldaImm(244)
    .staZp(ZP_ENEMY_X)
    .ldaZp(ZP_RNG)
    .clc()
    .adcImm(37)
    .eorZp(ZP_FRAME)
    .staZp(ZP_RNG)
    .andImm(0x7f)
    .clc()
    .adcImm(36)
    .staZp(ZP_ENEMY_Y);

  // Collision detection: laser vs asteroid
  asm.label('CHK_HIT')
    .ldaZp(ZP_LASER_ON)
    .beq('UPD_EXPLODE')
    // |laser_x - enemy_x| < 12
    .ldaZp(ZP_LASER_X)
    .sec()
    .sbcZp(ZP_ENEMY_X)
    .clc()
    .adcImm(10)
    .cmpImm(20)
    .bcs('UPD_EXPLODE')
    // |laser_y - enemy_y| < 12
    .ldaZp(ZP_LASER_Y)
    .sec()
    .sbcZp(ZP_ENEMY_Y)
    .clc()
    .adcImm(10)
    .cmpImm(20)
    .bcs('UPD_EXPLODE')

    // HIT! Trigger explosion, sound, score++
    .ldaImm(0)
    .staZp(ZP_LASER_ON)
    .ldaZp(ZP_ENEMY_X)
    .staZp(ZP_EXPLODE_X)
    .ldaZp(ZP_ENEMY_Y)
    .staZp(ZP_EXPLODE_Y)
    .ldaImm(14)
    .staZp(ZP_EXPLODE_T)

    // Noise explosion SFX
    .ldaImm(0x1c)
    .staAbs(0x400c)
    .ldaImm(0x0b)
    .staAbs(0x400e)
    .ldaImm(0x28)
    .staAbs(0x400f)

    // Respawn enemy
    .ldaImm(244)
    .staZp(ZP_ENEMY_X)
    .ldaZp(ZP_RNG)
    .clc()
    .adcImm(53)
    .eorZp(ZP_SHIP_Y)
    .staZp(ZP_RNG)
    .andImm(0x7f)
    .clc()
    .adcImm(34)
    .staZp(ZP_ENEMY_Y)

    // BCD-style 2-digit score increment
    .incZp(ZP_SCORE_LO)
    .ldaZp(ZP_SCORE_LO)
    .cmpImm(10)
    .bcc('UPD_EXPLODE')
    .ldaImm(0)
    .staZp(ZP_SCORE_LO)
    .incZp(ZP_SCORE_HI)
    .ldaZp(ZP_SCORE_HI)
    .cmpImm(10)
    .bcc('UPD_EXPLODE')
    .ldaImm(0)
    .staZp(ZP_SCORE_HI);

  asm.label('UPD_EXPLODE')
    .ldaZp(ZP_EXPLODE_T)
    .beq('DRAW_OAM')
    .decZp(ZP_EXPLODE_T);

  // --- Render OAM Sprites ($0200+) ---
  asm.label('DRAW_OAM')
    // Ship 2x2 metasprite (Sprites 0..3)
    // Sprite 0: Top-Left
    .ldaZp(ZP_SHIP_Y)
    .staAbs(0x0200)
    .ldaImm(0x10)
    .staAbs(0x0201)
    .ldaZp(ZP_SHIP_ATTR)
    .staAbs(0x0202)
    .ldaZp(ZP_SHIP_X)
    .staAbs(0x0203)
    // Sprite 1: Top-Right
    .ldaZp(ZP_SHIP_Y)
    .staAbs(0x0204)
    .ldaImm(0x11)
    .staAbs(0x0205)
    .ldaZp(ZP_SHIP_ATTR)
    .staAbs(0x0206)
    .ldaZp(ZP_SHIP_X)
    .clc()
    .adcImm(8)
    .staAbs(0x0207)
    // Sprite 2: Bottom-Left
    .ldaZp(ZP_SHIP_Y)
    .clc()
    .adcImm(8)
    .staAbs(0x0208)
    .ldaImm(0x12)
    .staAbs(0x0209)
    .ldaZp(ZP_SHIP_ATTR)
    .staAbs(0x020a)
    .ldaZp(ZP_SHIP_X)
    .staAbs(0x020b)
    // Sprite 3: Bottom-Right
    .ldaZp(ZP_SHIP_Y)
    .clc()
    .adcImm(8)
    .staAbs(0x020c)
    .ldaImm(0x13)
    .staAbs(0x020d)
    .ldaZp(ZP_SHIP_ATTR)
    .staAbs(0x020e)
    .ldaZp(ZP_SHIP_X)
    .clc()
    .adcImm(8)
    .staAbs(0x020f);

  // Sprite 4: Laser
  asm.ldaZp(ZP_LASER_ON)
    .beq('HIDE_LASER')
    .ldaZp(ZP_LASER_Y)
    .staAbs(0x0210)
    .ldaImm(0x14)
    .staAbs(0x0211)
    .ldaImm(0x01)
    .staAbs(0x0212)
    .ldaZp(ZP_LASER_X)
    .staAbs(0x0213)
    .jmp('DRAW_ENEMY')
    .label('HIDE_LASER')
    .ldaImm(0xfe)
    .staAbs(0x0210);

  // Sprite 5: Asteroid
  asm.label('DRAW_ENEMY')
    .ldaZp(ZP_ENEMY_Y)
    .staAbs(0x0214)
    .ldaImm(0x15)
    .staAbs(0x0215)
    .ldaImm(0x02)
    .staAbs(0x0216)
    .ldaZp(ZP_ENEMY_X)
    .staAbs(0x0217);

  // Sprite 6: Explosion
  asm.ldaZp(ZP_EXPLODE_T)
    .beq('HIDE_EXP')
    .ldaZp(ZP_EXPLODE_Y)
    .staAbs(0x0218)
    .ldaImm(0x16)
    .staAbs(0x0219)
    .ldaImm(0x01)
    .staAbs(0x021a)
    .ldaZp(ZP_EXPLODE_X)
    .staAbs(0x021b)
    .jmp('DRAW_SCORE')
    .label('HIDE_EXP')
    .ldaImm(0xfe)
    .staAbs(0x0218);

  // Sprites 7 & 8: 2-digit Score HUD (top-left)
  asm.label('DRAW_SCORE')
    .ldaImm(14)
    .staAbs(0x021c)
    .ldaZp(ZP_SCORE_HI)
    .clc()
    .adcImm(0x30)
    .staAbs(0x021d)
    .ldaImm(0x03)
    .staAbs(0x021e)
    .ldaImm(16)
    .staAbs(0x021f)

    .ldaImm(14)
    .staAbs(0x0220)
    .ldaZp(ZP_SCORE_LO)
    .clc()
    .adcImm(0x30)
    .staAbs(0x0221)
    .ldaImm(0x03)
    .staAbs(0x0222)
    .ldaImm(25)
    .staAbs(0x0223);

  // Avoid unused warning on ZP_TMP
  asm.ldaZp(ZP_TMP).rti();

  asm.label('IRQ').rti();

  // 32-byte NES palette (16 BG + 16 Sprite)
  asm.label('PALETTE_DATA').db(
    // BG Palettes: deep space, crimson ridges, amber glow, slate
    0x0f, 0x00, 0x10, 0x30,
    0x0f, 0x06, 0x16, 0x27,
    0x0f, 0x01, 0x11, 0x21,
    0x0f, 0x07, 0x17, 0x27,
    // Sprite Palettes
    0x0f, 0x06, 0x16, 0x30, // 0: Crimson/White Starfighter
    0x0f, 0x16, 0x27, 0x38, // 1: Gold/Amber Laser & Explosion
    0x0f, 0x00, 0x10, 0x26, // 2: Metallic Asteroid
    0x0f, 0x11, 0x28, 0x30  // 3: Score HUD
  );

  const prg = asm.compilePrg16k('NMI', 'RESET', 'IRQ');
  return buildInesRom(prg, chr, true);
}

/**
 * 2. CITADEL VIDEO & AUDIO TEST CARTRIDGE (Original Legal Homebrew)
 * - Displays crisp 8x8 NES calibration grid, pixel citadel silhouette & color bars
 * - D-Pad moves calibration crosshair sprite across the entire 256x240 frame
 * - A / B / SELECT / START play distinct NES APU notes (Pulse 1, Pulse 2, Triangle, Noise)
 */
export function buildCitadelTestRom(): Uint8Array {
  const chr = new Uint8Array(8192);

  // Tile 0: dark sky
  writeTile(chr, 0x00, [
    '00000000', '00000000', '00000000', '00000000',
    '00000000', '00000000', '00000000', '00000000',
  ]);
  // Tile 1: solid block color 1
  writeTile(chr, 0x01, Array(8).fill('11111111'));
  // Tile 2: solid block color 2
  writeTile(chr, 0x02, Array(8).fill('22222222'));
  // Tile 3: solid block color 3
  writeTile(chr, 0x03, Array(8).fill('33333333'));
  // Tile 4: checkerboard pixel-perfect test tile
  writeTile(chr, 0x04, [
    '30303030', '03030303', '30303030', '03030303',
    '30303030', '03030303', '30303030', '03030303',
  ]);
  // Tile 5: castle battlement
  writeTile(chr, 0x05, [
    '11001100', '11001100', '11111111', '12111121',
    '11111111', '11122111', '11122111', '11111111',
  ]);
  // Tile 6: crosshair sprite
  writeTile(chr, 0x06, [
    '00033000', '00033000', '00022000', '33211233',
    '33211233', '00022000', '00033000', '00033000',
  ]);

  const ZP_CUR_X = 0x00;
  const ZP_CUR_Y = 0x01;
  const ZP_PAD = 0x02;
  const ZP_PREV = 0x03;

  const asm = new Assembler6502(0xc000);

  asm.label('RESET')
    .sei()
    .cld()
    .ldxImm(0x40)
    .stxAbs(0x4017)
    .ldxImm(0xff)
    .txs()
    .inx()
    .stxAbs(0x2000)
    .stxAbs(0x2001)
    .stxAbs(0x4010);

  asm.label('VB1').bitAbs(0x2002).bpl('VB1');

  asm.ldxImm(0x00)
    .label('CLR')
    .ldaImm(0x00)
    .staAbsX(0x0000)
    .ldaImm(0xfe)
    .staAbsX(0x0200)
    .inx()
    .bne('CLR');

  asm.label('VB2').bitAbs(0x2002).bpl('VB2');

  // Palette
  asm.ldaAbs(0x2002)
    .ldaImm(0x3f).staAbs(0x2006)
    .ldaImm(0x00).staAbs(0x2006)
    .ldxImm(0x00)
    .label('PAL_LP')
    .ldaLabelX('PAL')
    .staAbs(0x2007)
    .inx()
    .cpxImm(0x20)
    .bne('PAL_LP');

  // Nametable: 30 rows x 32 cols
  asm.ldaAbs(0x2002)
    .ldaImm(0x20).staAbs(0x2006)
    .ldaImm(0x00).staAbs(0x2006);

  // Row 0..1: border checkerboard (64 tiles)
  asm.ldxImm(64).ldaImm(0x04)
    .label('TOP_BAR').staAbs(0x2007).dex().bne('TOP_BAR');

  // Rows 2..15: color bars (14 rows x 32)
  asm.ldyImm(14)
    .label('BAR_ROWS')
    .ldxImm(0x00)
    .label('BAR_COLS')
    .txa()
    .lsrA()
    .lsrA()
    .lsrA() // 0..3 across 32 columns
    .staAbs(0x2007)
    .inx()
    .cpxImm(32)
    .bne('BAR_COLS')
    .dey()
    .bne('BAR_ROWS');

  // Rows 16..27: Citadel wall battlements (12 rows x 32 = 384 -> 2 loops of 192)
  asm.ldxImm(192).ldaImm(0x05)
    .label('WALL1').staAbs(0x2007).dex().bne('WALL1');
  asm.ldxImm(192).ldaImm(0x01)
    .label('WALL2').staAbs(0x2007).dex().bne('WALL2');

  // Rows 28..29: bottom checkerboard border (64 tiles)
  asm.ldxImm(64).ldaImm(0x04)
    .label('BOT_BAR').staAbs(0x2007).dex().bne('BOT_BAR');

  // Attributes (64 bytes, alternating palettes)
  asm.ldxImm(0x00)
    .label('ATTR_LP')
    .txa()
    .andImm(0x03)
    .tay()
    .ldaLabelY('ATTR_VALS')
    .staAbs(0x2007)
    .inx()
    .cpxImm(64)
    .bne('ATTR_LP');

  asm.ldaImm(124).staZp(ZP_CUR_X)
    .ldaImm(116).staZp(ZP_CUR_Y)
    .ldaImm(0x0f).staAbs(0x4015)
    .ldaImm(0x80).staAbs(0x2000)
    .ldaImm(0x1e).staAbs(0x2001);

  asm.label('LOOP').jmp('LOOP');

  asm.label('NMI')
    .ldaImm(0x00).staAbs(0x2003)
    .ldaImm(0x02).staAbs(0x4014)
    .ldaAbs(0x2002)
    .ldaImm(0x00).staAbs(0x2005)
    .staAbs(0x2005)

    .ldaZp(ZP_PAD).staZp(ZP_PREV)
    .ldaImm(0x01).staAbs(0x4016)
    .ldaImm(0x00).staAbs(0x4016)
    .ldxImm(0x08)
    .label('RP')
    .ldaAbs(0x4016).lsrA().rolZp(ZP_PAD)
    .dex().bne('RP');

  // D-Pad moves cursor
  asm.ldaZp(ZP_PAD).andImm(0x08).beq('D1')
    .ldaZp(ZP_CUR_Y).cmpImm(8).bcc('D1')
    .sec().sbcImm(2).staZp(ZP_CUR_Y);
  asm.label('D1').ldaZp(ZP_PAD).andImm(0x04).beq('D2')
    .ldaZp(ZP_CUR_Y).cmpImm(224).bcs('D2')
    .clc().adcImm(2).staZp(ZP_CUR_Y);
  asm.label('D2').ldaZp(ZP_PAD).andImm(0x02).beq('D3')
    .ldaZp(ZP_CUR_X).cmpImm(4).bcc('D3')
    .sec().sbcImm(2).staZp(ZP_CUR_X);
  asm.label('D3').ldaZp(ZP_PAD).andImm(0x01).beq('SND_A')
    .ldaZp(ZP_CUR_X).cmpImm(244).bcs('SND_A')
    .clc().adcImm(2).staZp(ZP_CUR_X);

  // A: Pulse 1 C5 tone
  asm.label('SND_A')
    .ldaZp(ZP_PAD).andImm(0x80).beq('SND_B')
    .ldaZp(ZP_PREV).andImm(0x80).bne('SND_B')
    .ldaImm(0x8a).staAbs(0x4000)
    .ldaImm(0x00).staAbs(0x4001)
    .ldaImm(0xd5).staAbs(0x4002)
    .ldaImm(0x20).staAbs(0x4003);

  // B: Pulse 2 E5 tone
  asm.label('SND_B')
    .ldaZp(ZP_PAD).andImm(0x40).beq('SND_SEL')
    .ldaZp(ZP_PREV).andImm(0x40).bne('SND_SEL')
    .ldaImm(0x8a).staAbs(0x4004)
    .ldaImm(0x00).staAbs(0x4005)
    .ldaImm(0xa9).staAbs(0x4006)
    .ldaImm(0x20).staAbs(0x4007);

  // SELECT: Triangle G4 tone
  asm.label('SND_SEL')
    .ldaZp(ZP_PAD).andImm(0x20).beq('SND_ST')
    .ldaZp(ZP_PREV).andImm(0x20).bne('SND_ST')
    .ldaImm(0x8f).staAbs(0x4008)
    .ldaImm(0x8e).staAbs(0x400a)
    .ldaImm(0x28).staAbs(0x400b);

  // START: Noise percussion click
  asm.label('SND_ST')
    .ldaZp(ZP_PAD).andImm(0x10).beq('DRAW')
    .ldaZp(ZP_PREV).andImm(0x10).bne('DRAW')
    .ldaImm(0x18).staAbs(0x400c)
    .ldaImm(0x06).staAbs(0x400e)
    .ldaImm(0x18).staAbs(0x400f);

  // Draw Crosshair Sprite 0
  asm.label('DRAW')
    .ldaZp(ZP_CUR_Y).staAbs(0x0200)
    .ldaImm(0x06).staAbs(0x0201)
    .ldaImm(0x00).staAbs(0x0202)
    .ldaZp(ZP_CUR_X).staAbs(0x0203)
    .rti();

  asm.label('IRQ').rti();

  asm.label('ATTR_VALS').db(0x00, 0x55, 0xaa, 0xff);

  asm.label('PAL').db(
    0x0f, 0x06, 0x16, 0x27,
    0x0f, 0x01, 0x11, 0x21,
    0x0f, 0x09, 0x1a, 0x2a,
    0x0f, 0x00, 0x10, 0x30,
    0x0f, 0x16, 0x27, 0x30,
    0x0f, 0x11, 0x21, 0x30,
    0x0f, 0x1a, 0x2a, 0x30,
    0x0f, 0x00, 0x10, 0x30
  );

  const prg = asm.compilePrg16k('NMI', 'RESET', 'IRQ');
  return buildInesRom(prg, chr, false);
}

export const HOMEBREW_CARTRIDGES: HomebrewCartridgeSpec[] = [
  {
    fileName: 'Starfield_8Bit_Homebrew.nes',
    title: 'Starfield 8-Bit (Homebrew)',
    description:
      'Original 6502-Space-Shooter mit scrollendem Sternenfeld, Laser-APU-Sound, Asteroiden und Punktestand.',
    coverVariant: 'starfield',
    build: buildStarfieldHomebrewRom,
  },
  {
    fileName: 'Citadel_Kalibrierung_Homebrew.nes',
    title: 'Citadel Bild- & Audio-Test (Homebrew)',
    description:
      'Original 6502-Test-Cartridge für 4:3/Integer-Scaling, CRT-Filter, D-Pad-Fadenkreuz und NES-APU-Kanäle.',
    coverVariant: 'citadel',
    build: buildCitadelTestRom,
  },
];
