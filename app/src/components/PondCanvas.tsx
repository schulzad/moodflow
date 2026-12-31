import { useEffect, useImperativeHandle, useRef, forwardRef } from 'react';
import type { PondSurface } from '../lib/weather';

export interface PondRippleRequest {
  x: number;
  y: number;
  strength?: 'whisper' | 'wake' | 'settle';
  color?: string;
  /** Multiplies expansion speed; below 1 spreads more slowly */
  pace?: number;
}

export interface PondBreathRequest {
  x: number;
  y: number;
  inhaleMs: number;
  exhaleMs: number;
  /** Hold the ring at a fixed size (prefers-reduced-motion) */
  still: boolean;
}

export interface PondCanvasHandle {
  spawnRipple: (req: PondRippleRequest) => void;
  startBreath: (req: PondBreathRequest) => void;
  stopBreath: () => void;
}

interface PondCanvasProps {
  surface: PondSurface;
  dimmed?: boolean;
}

interface ActiveRipple {
  x: number;
  y: number;
  radius: number;
  maxRadius: number;
  speed: number;
  alpha: number;
  lineWidth: number;
  rgb: [number, number, number];
  secondary?: boolean;
}

const BREATH_MIN_RADIUS = 58;
const BREATH_MAX_RADIUS = 140;
const BREATH_FADE_MS = 700;

function parseHex(hex: string): [number, number, number] {
  const clean = hex.replace('#', '');
  return [
    parseInt(clean.slice(0, 2), 16) || 20,
    parseInt(clean.slice(2, 4), 16) || 40,
    parseInt(clean.slice(4, 6), 16) || 60,
  ];
}

function lerp(a: number, b: number, t: number): number {
  return a + (b - a) * t;
}

function lerpRgb(
  a: [number, number, number],
  b: [number, number, number],
  t: number,
): [number, number, number] {
  return [lerp(a[0], b[0], t), lerp(a[1], b[1], t), lerp(a[2], b[2], t)];
}

function rgbStr(c: [number, number, number], alpha = 1): string {
  return `rgba(${Math.round(c[0])}, ${Math.round(c[1])}, ${Math.round(c[2])}, ${alpha.toFixed(3)})`;
}

/**
 * Full-bleed atmospheric pond surface rendered on HTML5 canvas.
 * Smoothly interpolates sky reflections, wave cadence, and expanding concentric ripples.
 */
export const PondCanvas = forwardRef<PondCanvasHandle, PondCanvasProps>(
  function PondCanvas({ surface, dimmed = false }, ref) {
    const canvasRef = useRef<HTMLCanvasElement | null>(null);
    const targetRef = useRef<PondSurface>(surface);
    const dimmedRef = useRef<boolean>(dimmed);
    const ripplesRef = useRef<ActiveRipple[]>([]);
    const breathRef = useRef<(PondBreathRequest & { startedAt: number }) | null>(null);

    useEffect(() => {
      targetRef.current = surface;
      dimmedRef.current = dimmed;
    }, [surface, dimmed]);

    useImperativeHandle(ref, () => ({
      spawnRipple({ x, y, strength = 'settle', color, pace = 1 }) {
        const rgb = parseHex(color ?? targetRef.current.shimmer_tone);
        if (strength === 'wake') {
          ripplesRef.current.push({
            x,
            y,
            radius: 10,
            maxRadius: 110,
            speed: 55,
            alpha: 0.24,
            lineWidth: 1.1,
            rgb,
          });
          return;
        }

        if (strength === 'whisper') {
          ripplesRef.current.push({
            x,
            y,
            radius: 8,
            maxRadius: 150,
            speed: 42,
            alpha: 0.22,
            lineWidth: 1.2,
            rgb,
          });
          return;
        }

        // Settle: lush triple-ring concentric pond bloom
        ripplesRef.current.push(
          {
            x,
            y,
            radius: 12,
            maxRadius: Math.max(window.innerWidth, window.innerHeight) * 0.62,
            speed: 108 * pace,
            alpha: 0.42,
            lineWidth: 1.8,
            rgb,
          },
          {
            x,
            y,
            radius: 2,
            maxRadius: Math.max(window.innerWidth, window.innerHeight) * 0.48,
            speed: 78 * pace,
            alpha: 0.28,
            lineWidth: 1.25,
            rgb,
            secondary: true,
          },
          {
            x,
            y,
            radius: 0,
            maxRadius: Math.max(window.innerWidth, window.innerHeight) * 0.32,
            speed: 54 * pace,
            alpha: 0.18,
            lineWidth: 0.9,
            rgb,
            secondary: true,
          },
        );
      },
      startBreath(req) {
        breathRef.current = { ...req, startedAt: performance.now() };
      },
      stopBreath() {
        breathRef.current = null;
      },
    }));

    useEffect(() => {
      const canvas = canvasRef.current;
      if (!canvas) return;
      const ctx = canvas.getContext('2d');
      if (!ctx) return;

      let animId = 0;
      let width = window.innerWidth;
      let height = window.innerHeight;

      const resize = () => {
        const dpr = Math.min(window.devicePixelRatio || 1, 2);
        width = window.innerWidth;
        height = window.innerHeight;
        canvas.width = Math.floor(width * dpr);
        canvas.height = Math.floor(height * dpr);
        canvas.style.width = `${width}px`;
        canvas.style.height = `${height}px`;
        ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
      };

      resize();
      window.addEventListener('resize', resize);

      // Live interpolated state so color & wave transitions feel liquid
      const cur = {
        deep: parseHex(targetRef.current.deep_tone),
        mid: parseHex(targetRef.current.mid_tone),
        sky: parseHex(targetRef.current.sky_tone),
        shimmer: parseHex(targetRef.current.shimmer_tone),
        glow: parseHex(targetRef.current.glow_tone),
        vignette: parseHex(targetRef.current.vignette_tone),
        vignetteAlpha: targetRef.current.vignette_alpha,
        gain: targetRef.current.stroke_gain,
        lum: targetRef.current.luminance,
        freq: targetRef.current.ripple_frequency,
        amp: targetRef.current.ripple_amplitude,
        dimFactor: dimmedRef.current ? 1 : 0,
      };

      let lastTime = performance.now();
      let phase = 0;
      let nextAmbientDrop = 4.2;

      const render = (now: number) => {
        const dt = Math.min((now - lastTime) / 1000, 0.05);
        lastTime = now;

        const target = targetRef.current;
        const rate = 1 - Math.exp(-dt * 3.4);

        cur.deep = lerpRgb(cur.deep, parseHex(target.deep_tone), rate);
        cur.mid = lerpRgb(cur.mid, parseHex(target.mid_tone), rate);
        cur.sky = lerpRgb(cur.sky, parseHex(target.sky_tone), rate);
        cur.shimmer = lerpRgb(cur.shimmer, parseHex(target.shimmer_tone), rate);
        cur.glow = lerpRgb(cur.glow, parseHex(target.glow_tone), rate);
        cur.vignette = lerpRgb(cur.vignette, parseHex(target.vignette_tone), rate);
        cur.vignetteAlpha = lerp(cur.vignetteAlpha, target.vignette_alpha, rate);
        cur.gain = lerp(cur.gain, target.stroke_gain, rate);
        cur.lum = lerp(cur.lum, target.luminance, rate);
        cur.freq = lerp(cur.freq, target.ripple_frequency, rate);
        cur.amp = lerp(cur.amp, target.ripple_amplitude, rate);
        cur.dimFactor = lerp(cur.dimFactor, dimmedRef.current ? 1 : 0, rate);

        phase += dt * (0.45 + cur.freq * 0.9);

        // Occasional ultra-gentle ambient drop on the pond
        nextAmbientDrop -= dt;
        if (nextAmbientDrop <= 0 && ripplesRef.current.length < 4 && cur.dimFactor < 0.3) {
          nextAmbientDrop = 6 + Math.random() * 7;
          ripplesRef.current.push({
            x: width * (0.2 + Math.random() * 0.6),
            y: height * (0.24 + Math.random() * 0.44),
            radius: 4,
            maxRadius: 110 + Math.random() * 70,
            speed: 22 + cur.freq * 10,
            alpha: 0.11,
            lineWidth: 0.9,
            rgb: cur.shimmer,
          });
        }

        // 1. Base vertical pond-to-sky reflection gradient
        const baseGrad = ctx.createLinearGradient(0, 0, 0, height);
        baseGrad.addColorStop(0, rgbStr(cur.sky, 1));
        baseGrad.addColorStop(0.46, rgbStr(cur.mid, 1));
        baseGrad.addColorStop(1, rgbStr(cur.deep, 1));
        ctx.fillStyle = baseGrad;
        ctx.fillRect(0, 0, width, height);

        // 2. Soft upper sky light reflection bloom on the water
        const glowX = width * 0.5 + Math.sin(phase * 0.25) * width * 0.05;
        const glowY = height * 0.22;
        const glowRadius = Math.max(width, height) * 0.68;
        const skyGlow = ctx.createRadialGradient(glowX, glowY, 0, glowX, glowY, glowRadius);
        const glowAlpha = (0.12 + cur.lum * 0.24) * (1 - cur.dimFactor * 0.5);
        skyGlow.addColorStop(0, rgbStr(cur.glow, glowAlpha));
        skyGlow.addColorStop(0.42, rgbStr(cur.sky, glowAlpha * 0.35));
        skyGlow.addColorStop(1, rgbStr(cur.sky, 0));
        ctx.fillStyle = skyGlow;
        ctx.fillRect(0, 0, width, height);

        // 3. Layered horizontal silk-water reflection bands
        const bandCount = 11;
        const waveScale = 4 + cur.amp * 18;
        const freqScale = 0.0032 + cur.freq * 0.0024;
        const bandAlphaBase = (0.025 + cur.lum * 0.036) * cur.gain * (1 - cur.dimFactor * 0.45);

        for (let b = 0; b < bandCount; b++) {
          const norm = b / (bandCount - 1);
          const baseY = height * (0.18 + norm * 0.74);
          const dir = b % 2 === 0 ? 1 : -1;
          const speed = phase * (0.7 + (b % 3) * 0.25) * dir;
          const localAmp = waveScale * (0.45 + norm * 0.65);

          ctx.beginPath();
          const step = Math.max(24, Math.floor(width / 36));
          for (let x = -step; x <= width + step; x += step) {
            const w1 = Math.sin(x * freqScale + speed + b * 1.3) * localAmp;
            const w2 =
              Math.cos(x * freqScale * 1.9 - speed * 0.8 + b) * (localAmp * 0.42);
            const y = baseY + w1 + w2;
            if (x === -step) ctx.moveTo(x, y);
            else ctx.lineTo(x, y);
          }

          const highlight = Math.sin(norm * Math.PI);
          ctx.strokeStyle = rgbStr(cur.shimmer, bandAlphaBase * (0.5 + highlight));
          ctx.lineWidth = 1 + (1 - norm) * 0.6;
          ctx.stroke();
        }

        // 4. Subtle wind shimmer glints when energy > 0 (higher frequency)
        if (cur.freq > 0.85) {
          const windIntensity = Math.min(1, (cur.freq - 0.85) / 1.1);
          const glintCount = Math.floor(14 * windIntensity);
          ctx.lineCap = 'round';
          for (let i = 0; i < glintCount; i++) {
            const seed = i * 97.31;
            const gx = ((Math.sin(seed) * 0.5 + 0.5) * width + phase * 18 * (i % 2 === 0 ? 1 : -0.6)) % width;
            const safeX = gx < 0 ? gx + width : gx;
            const gy = height * (0.16 + ((Math.cos(seed * 1.7) * 0.5 + 0.5) * 0.68));
            const pulse = Math.max(0, Math.sin(phase * 2.2 + seed));
            const len = 14 + pulse * 26;
            ctx.beginPath();
            ctx.moveTo(safeX - len * 0.5, gy);
            ctx.lineTo(safeX + len * 0.5, gy);
            ctx.strokeStyle = rgbStr(cur.shimmer, pulse * 0.14 * cur.gain * windIntensity * (1 - cur.dimFactor * 0.5));
            ctx.lineWidth = 1;
            ctx.stroke();
          }
        }

        // 5. Expanding concentric water ripples
        const remaining: ActiveRipple[] = [];
        for (const r of ripplesRef.current) {
          r.radius += r.speed * dt;
          const progress = r.radius / r.maxRadius;
          if (progress >= 1) continue;

          // Smooth ease-out fade
          const fade = Math.pow(1 - progress, 1.85);
          const drawAlpha = r.alpha * cur.gain * fade * (1 - cur.dimFactor * 0.4);

          if (drawAlpha > 0.004) {
            ctx.save();
            // Slight vertical perspective squash gives the illusion of looking across water
            ctx.translate(r.x, r.y);
            ctx.scale(1, 0.84);
            ctx.beginPath();
            ctx.arc(0, 0, r.radius, 0, Math.PI * 2);
            ctx.strokeStyle = rgbStr(r.rgb, drawAlpha);
            ctx.lineWidth = Math.max(0.6, r.lineWidth * (1 - progress * 0.45));
            ctx.stroke();
            ctx.restore();
          }

          remaining.push(r);
        }
        ripplesRef.current = remaining;

        // 6. Single guided breath ring
        const breath = breathRef.current;
        if (breath) {
          const elapsed = Math.max(0, performance.now() - breath.startedAt);
          const total = breath.inhaleMs + breath.exhaleMs;
          if (elapsed >= total) {
            breathRef.current = null;
          } else {
            const linear =
              elapsed < breath.inhaleMs
                ? elapsed / breath.inhaleMs
                : 1 - (elapsed - breath.inhaleMs) / breath.exhaleMs;
            const fill = breath.still ? 0.5 : 0.5 - 0.5 * Math.cos(linear * Math.PI);
            const maxRadius = Math.min(BREATH_MAX_RADIUS, width * 0.42);
            const radius = lerp(BREATH_MIN_RADIUS, maxRadius, fill);
            const alpha =
              Math.min(1, elapsed / BREATH_FADE_MS, (total - elapsed) / BREATH_FADE_MS) *
              (1 - cur.dimFactor * 0.6);

            ctx.save();
            ctx.translate(breath.x, breath.y);
            ctx.scale(1, 0.84);
            ctx.beginPath();
            ctx.arc(0, 0, radius, 0, Math.PI * 2);
            ctx.strokeStyle = rgbStr(cur.shimmer, alpha * 0.16);
            ctx.lineWidth = 12;
            ctx.stroke();
            ctx.strokeStyle = rgbStr(cur.shimmer, alpha * 0.75);
            ctx.lineWidth = 2;
            ctx.stroke();
            ctx.restore();
          }
        }

        // 7. Soft deep vignette around outer edges for calm focal stillness
        const vignette = ctx.createRadialGradient(
          width * 0.5,
          height * 0.46,
          Math.min(width, height) * 0.25,
          width * 0.5,
          height * 0.5,
          Math.max(width, height) * 0.78,
        );
        vignette.addColorStop(0, rgbStr(cur.vignette, 0));
        vignette.addColorStop(1, rgbStr(cur.vignette, cur.vignetteAlpha * (1 + cur.dimFactor)));
        ctx.fillStyle = vignette;
        ctx.fillRect(0, 0, width, height);

        animId = requestAnimationFrame(render);
      };

      animId = requestAnimationFrame(render);

      return () => {
        cancelAnimationFrame(animId);
        window.removeEventListener('resize', resize);
      };
    }, []);

    return (
      <canvas
        ref={canvasRef}
        aria-hidden="true"
        className="fixed inset-0 h-full w-full pointer-events-none"
      />
    );
  },
);
