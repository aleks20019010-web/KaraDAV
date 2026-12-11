/**
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import React, { useEffect, useRef } from 'react';

export const LiquidBackground: React.FC<{ isDark?: boolean }> = ({ isDark = true }) => {
  const canvasRef = useRef<HTMLCanvasElement>(null);

  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const ctx = canvas.getContext('2d');
    if (!ctx) return;

    let animationFrameId: number;
    let width = (canvas.width = window.innerWidth);
    let height = (canvas.height = window.innerHeight);

    const handleResize = () => {
      if (!canvas) return;
      width = canvas.width = window.innerWidth;
      height = canvas.height = window.innerHeight;
    };
    window.addEventListener('resize', handleResize);

    const startTime = Date.now();

    // Palettes matching the Kotlin LiquidWaveBackgroundView
    const darkPalettes = [
      { c1: [0, 229, 255], c2: [0, 255, 157], c3: [255, 46, 99] },   // Cyan -> Emerald -> Red
      { c1: [0, 229, 255], c2: [124, 77, 255], c3: [61, 90, 254] },  // Cyan -> Violet -> Indigo
      { c1: [255, 46, 99], c2: [213, 0, 249], c3: [0, 229, 255] },   // Red -> Purple -> Cyan
      { c1: [0, 245, 212], c2: [0, 176, 255], c3: [101, 31, 255] },  // Emerald -> Sky -> Indigo
      { c1: [255, 176, 0], c2: [255, 46, 99], c3: [142, 36, 170] },  // Amber -> Red -> Plum
    ];

    const render = () => {
      const timeSec = (Date.now() - startTime) / 1000.0;
      ctx.clearRect(0, 0, width, height);

      // Base background
      ctx.fillStyle = isDark ? '#05070e' : '#f4f1ea';
      ctx.fillRect(0, 0, width, height);

      const paletteDuration = 22.0;
      const cyclePos = (timeSec / paletteDuration) % darkPalettes.length;
      const idxA = Math.floor(cyclePos) % darkPalettes.length;
      const idxB = (idxA + 1) % darkPalettes.length;
      const rawFrac = cyclePos - idxA;
      const t = 0.5 - 0.5 * Math.cos(rawFrac * Math.PI);

      const pA = darkPalettes[idxA];
      const pB = darkPalettes[idxB];
      
      const c1 = [
        pA.c1[0] + (pB.c1[0] - pA.c1[0]) * t,
        pA.c1[1] + (pB.c1[1] - pA.c1[1]) * t,
        pA.c1[2] + (pB.c1[2] - pA.c1[2]) * t,
      ];
      const c2 = [
        pA.c2[0] + (pB.c2[0] - pA.c2[0]) * t,
        pA.c2[1] + (pB.c2[1] - pA.c2[1]) * t,
        pA.c2[2] + (pB.c2[2] - pA.c2[2]) * t,
      ];

      const phase = timeSec * 0.14;
      const maxDim = Math.max(width, height);

      // Blob 1
      const x1 = width * (0.5 + 0.24 * Math.cos(phase));
      const y1 = height * (0.42 + 0.18 * Math.sin(phase * 1.15));
      const r1 = maxDim * 0.78;
      const grad1 = ctx.createRadialGradient(x1, y1, 0, x1, y1, r1);
      grad1.addColorStop(0, `rgba(${c1[0]}, ${c1[1]}, ${c1[2]}, ${isDark ? 0.65 : 0.45})`);
      grad1.addColorStop(1, 'rgba(0,0,0,0)');
      ctx.fillStyle = grad1;
      ctx.beginPath();
      ctx.arc(x1, y1, r1, 0, Math.PI * 2);
      ctx.fill();

      // Blob 2
      const x2 = width * (0.48 + 0.26 * Math.sin(phase * 0.8 + 1.4));
      const y2 = height * (0.58 + 0.18 * Math.cos(phase * 0.9));
      const r2 = maxDim * 0.75;
      const grad2 = ctx.createRadialGradient(x2, y2, 0, x2, y2, r2);
      grad2.addColorStop(0, `rgba(${c2[0]}, ${c2[1]}, ${c2[2]}, ${isDark ? 0.55 : 0.35})`);
      grad2.addColorStop(1, 'rgba(0,0,0,0)');
      ctx.fillStyle = grad2;
      ctx.beginPath();
      ctx.arc(x2, y2, r2, 0, Math.PI * 2);
      ctx.fill();

      animationFrameId = requestAnimationFrame(render);
    };

    render();

    return () => {
      window.removeEventListener('resize', handleResize);
      cancelAnimationFrame(animationFrameId);
    };
  }, [isDark]);

  return (
    <canvas 
      ref={canvasRef} 
      className="fixed inset-0 pointer-events-none z-0 w-full h-full object-cover"
    />
  );
};
