/**
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import express from 'express';
import { createServer as createViteServer } from 'vite';
import path from 'path';
import { fileURLToPath } from 'url';
import dotenv from 'dotenv';
import { GoogleGenAI } from '@google/genai';

dotenv.config();

const __dirname = path.dirname(fileURLToPath(import.meta.url));

async function startServer() {
  const app = express();
  const PORT = process.env.PORT || 3000;

  app.use(express.json({ limit: '100mb' }));
  app.use(express.urlencoded({ limit: '100mb', extended: true }));

  const ai = new GoogleGenAI({ apiKey: process.env.GEMINI_API_KEY || '' });

  app.all('/api/webdav/*', async (req, res) => {
    try {
      const targetUrlHeader = req.headers['x-webdav-url'] as string;
      const username = req.headers['x-webdav-user'] as string;
      const password = req.headers['x-webdav-pass'] as string;

      if (!targetUrlHeader) {
        return res.status(400).json({ error: 'Missing X-WebDAV-URL header' });
      }

      const params = req.params as Record<string, string>;
      const subPath = params['0'] || '';
      const baseUrl = targetUrlHeader.endsWith('/') ? targetUrlHeader.slice(0, -1) : targetUrlHeader;
      const targetUrl = `${baseUrl}/${subPath}${req.url.includes('?') ? req.url.substring(req.url.indexOf('?')) : ''}`;

      const headers: Record<string, string> = {};
      
      if (req.headers['content-type']) {
        headers['Content-Type'] = req.headers['content-type'] as string;
      }
      if (req.headers['depth']) {
        headers['Depth'] = req.headers['depth'] as string;
      }
      if (req.headers['destination']) {
        headers['Destination'] = req.headers['destination'] as string;
      }
      if (req.headers['if']) {
        headers['If'] = req.headers['if'] as string;
      }

      if (username || password) {
        const credentials = Buffer.from(`${username || ''}:${password || ''}`).toString('base64');
        headers['Authorization'] = `Basic ${credentials}`;
      }

      let body: any = undefined;
      if (!['GET', 'HEAD', 'OPTIONS'].includes(req.method)) {
        if (req.body && Object.keys(req.body).length > 0 && typeof req.body === 'object' && !Buffer.isBuffer(req.body)) {
          body = JSON.stringify(req.body);
        } else {
          body = req.body;
        }
      }

      let fetchResponse: Response;
      try {
        fetchResponse = await fetch(targetUrl, {
          method: req.method,
          headers,
          body: ['GET', 'HEAD', 'OPTIONS'].includes(req.method) ? undefined : body,
        });
      } catch (fetchErr: any) {
        console.warn(`WebDAV fetch failed to ${targetUrl}:`, fetchErr.message);
        return res.status(502).json({ 
          error: `Unable to reach KaraDAV server at ${targetUrl}. (Make sure the server is running and accessible)`,
          details: fetchErr.message 
        });
      }

      res.status(fetchResponse.status);
      
      fetchResponse.headers.forEach((val, key) => {
        if (!['content-encoding', 'transfer-encoding'].includes(key.toLowerCase())) {
          res.setHeader(key, val);
        }
      });

      const buffer = await fetchResponse.arrayBuffer();
      res.send(Buffer.from(buffer));
    } catch (error: any) {
      console.error('WebDAV Proxy Error:', error);
      res.status(500).json({ error: error.message || 'Failed to communicate with WebDAV server' });
    }
  });

  app.post('/api/ai/analyze', async (req, res) => {
    try {
      const { prompt, fileContent, fileName, mimeType } = req.body;
      
      if (!process.env.GEMINI_API_KEY) {
        return res.status(400).json({ error: 'Gemini API key is not configured.' });
      }

      const response = await ai.models.generateContent({
        model: 'gemini-2.5-flash',
        contents: [
          {
            role: 'user',
            parts: [
              { text: `You are an AI assistant built into FileBridge KaraDAV Hub, helping users manage, analyze, and search files on their WebDAV server.\n\nFile Name: ${fileName || 'Unknown'}\nMimeType: ${mimeType || 'text/plain'}\n\nUser Request: ${prompt}\n\nFile Content / Context:\n${fileContent || '(No content provided)'}` }
            ]
          }
        ]
      });

      res.json({ result: response.text });
    } catch (error: any) {
      console.error('AI Analysis Error:', error);
      res.status(500).json({ error: error.message || 'AI analysis failed' });
    }
  });

  if (process.env.NODE_ENV !== 'production') {
    const vite = await createViteServer({
      server: { middlewareMode: true },
      appType: 'spa',
    });
    app.use(vite.middlewares);
  } else {
    const distPath = path.resolve(__dirname, 'dist');
    app.use(express.static(distPath));
    app.get('*', (_, res) => {
      res.sendFile(path.resolve(distPath, 'index.html'));
    });
  }

  app.listen(Number(PORT), '0.0.0.0', () => {
    console.log(`KaraDAV Server running on http://localhost:${PORT}`);
  });
}

startServer();
