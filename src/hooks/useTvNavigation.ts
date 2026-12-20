import { useEffect, useRef } from 'react';

type Direction = 'up' | 'down' | 'left' | 'right';

function getFocusableElements(): HTMLElement[] {
  const nodes = Array.from(
    document.querySelectorAll<HTMLElement>('[data-tv-focus="true"]:not([disabled])')
  );
  return nodes.filter((el) => {
    const rect = el.getBoundingClientRect();
    return rect.width > 0 && rect.height > 0 && el.offsetParent !== null;
  });
}

function findNextSpatialTarget(
  current: HTMLElement,
  direction: Direction,
  candidates: HTMLElement[]
): HTMLElement | null {
  const cur = current.getBoundingClientRect();
  const cx = cur.left + cur.width / 2;
  const cy = cur.top + cur.height / 2;

  let best: HTMLElement | null = null;
  let bestScore = Number.POSITIVE_INFINITY;

  for (const el of candidates) {
    if (el === current) continue;
    const r = el.getBoundingClientRect();
    const tx = r.left + r.width / 2;
    const ty = r.top + r.height / 2;
    const dx = tx - cx;
    const dy = ty - cy;

    let primary = 0;
    let secondary = 0;

    if (direction === 'right') {
      if (dx <= 6) continue;
      primary = dx;
      secondary = Math.abs(dy);
    } else if (direction === 'left') {
      if (dx >= -6) continue;
      primary = -dx;
      secondary = Math.abs(dy);
    } else if (direction === 'down') {
      if (dy <= 6) continue;
      primary = dy;
      secondary = Math.abs(dx);
    } else if (direction === 'up') {
      if (dy >= -6) continue;
      primary = -dy;
      secondary = Math.abs(dx);
    }

    // Weight perpendicular drift higher so D-Pad stays aligned in rows/columns
    const score = primary + secondary * 2.4;
    if (score < bestScore) {
      bestScore = score;
      best = el;
    }
  }

  return best;
}

/**
 * Enables Fire TV Remote / Android TV D-Pad & Gamepad spatial navigation
 * across all `[data-tv-focus="true"]` elements when the emulator canvas is not active.
 */
export function useTvNavigation(enabled: boolean, onBack?: () => void) {
  const lastPadAction = useRef<number>(0);

  useEffect(() => {
    if (!enabled) return;

    const move = (dir: Direction) => {
      const active = document.activeElement as HTMLElement | null;
      const focusables = getFocusableElements();
      if (focusables.length === 0) return;

      if (!active || active.dataset.tvFocus !== 'true') {
        focusables[0].focus();
        return;
      }

      const next = findNextSpatialTarget(active, dir, focusables);
      if (next) {
        next.focus();
        next.scrollIntoView({ behavior: 'smooth', block: 'nearest', inline: 'nearest' });
      }
    };

    const handleKeyDown = (e: KeyboardEvent) => {
      const target = e.target as HTMLElement | null;
      const isTextInput =
        target &&
        (target.tagName === 'INPUT' || target.tagName === 'TEXTAREA') &&
        (target as HTMLInputElement).type !== 'checkbox';

      if (isTextInput) {
        if (e.key === 'Escape') {
          target.blur();
          onBack?.();
        } else if (e.key === 'ArrowDown') {
          e.preventDefault();
          move('down');
        }
        return;
      }

      if (e.key === 'ArrowUp') {
        e.preventDefault();
        move('up');
      } else if (e.key === 'ArrowDown') {
        e.preventDefault();
        move('down');
      } else if (e.key === 'ArrowLeft') {
        e.preventDefault();
        move('left');
      } else if (e.key === 'ArrowRight') {
        e.preventDefault();
        move('right');
      } else if (e.key === 'Escape' || e.key === 'Backspace') {
        e.preventDefault();
        onBack?.();
      }
    };

    window.addEventListener('keydown', handleKeyDown);

    // Poll HTML5 Gamepad D-Pad & A/B buttons for TV menu navigation
    let rafId = 0;
    const pollMenuGamepad = (now: number) => {
      rafId = requestAnimationFrame(pollMenuGamepad);
      if (!navigator.getGamepads) return;
      if (now - lastPadAction.current < 190) return;

      const pads = navigator.getGamepads();
      const pad = pads.find((p) => p && p.connected);
      if (!pad) return;

      const ax = pad.axes[0] ?? 0;
      const ay = pad.axes[1] ?? 0;

      if (pad.buttons[12]?.pressed || ay < -0.55) {
        lastPadAction.current = now;
        move('up');
      } else if (pad.buttons[13]?.pressed || ay > 0.55) {
        lastPadAction.current = now;
        move('down');
      } else if (pad.buttons[14]?.pressed || ax < -0.55) {
        lastPadAction.current = now;
        move('left');
      } else if (pad.buttons[15]?.pressed || ax > 0.55) {
        lastPadAction.current = now;
        move('right');
      } else if (pad.buttons[0]?.pressed) {
        lastPadAction.current = now + 80;
        const active = document.activeElement as HTMLElement | null;
        if (active && active.dataset.tvFocus === 'true') {
          active.click();
        }
      } else if (pad.buttons[1]?.pressed) {
        lastPadAction.current = now + 80;
        onBack?.();
      }
    };

    rafId = requestAnimationFrame(pollMenuGamepad);

    return () => {
      window.removeEventListener('keydown', handleKeyDown);
      cancelAnimationFrame(rafId);
    };
  }, [enabled, onBack]);
}
