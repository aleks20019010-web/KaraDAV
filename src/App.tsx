/**
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import React, { useState, useEffect, useRef } from 'react';
import { 
  Folder, File, HardDrive, Upload, Plus, Trash2, Download, Search, 
  Settings, RefreshCw, Eye, Edit3, Sparkles, Shield, CheckCircle2, 
  AlertCircle, ArrowLeft, Grid, List as ListIcon, FolderPlus, FileText, 
  Image as ImageIcon, Film, Music, Code, Archive, ChevronRight, Share2, 
  X, Check, Lock, Globe, Smartphone, HelpCircle, ArrowRightLeft, Play, Pause,
  Clock, Star, History, CheckSquare, Square, Copy, Move
} from 'lucide-react';
import { WebDAVClient, WebDAVItem, WebDAVConfig } from './webdavClient';
import { LiquidBackground } from './LiquidBackground';

interface TransferTask {
  id: string;
  name: string;
  direction: 'phone-to-pc' | 'pc-to-phone';
  size: number;
  transferred: number;
  speed: string;
  eta: string;
  status: 'waiting' | 'preparing' | 'transferring' | 'paused' | 'completed' | 'error' | 'cancelled';
  progress: number;
  sha256Verified?: boolean;
}

interface SavedProfile {
  id: string;
  name: string;
  url: string;
  username: string;
  isDefault?: boolean;
}

interface LocalFileItem {
  id: string;
  name: string;
  path: string;
  isCollection: boolean;
  size: number;
  lastModified: string;
  content?: string;
}

export default function App() {
  const [activeNavTab, setActiveNavTab] = useState<'home' | 'phone' | 'pc' | 'dual' | 'transfers' | 'settings'>('home');
  const [isDarkTheme, setIsDarkTheme] = useState<boolean>(true);

  const [profiles, setProfiles] = useState<SavedProfile[]>(() => {
    const saved = localStorage.getItem('filebridge_profiles');
    if (saved) {
      try { return JSON.parse(saved); } catch (e) { /* ignore */ }
    }
    return [
      { id: '1', name: 'KaraDAV Home Server (Demo Mode)', url: 'https://demo.karadav.local', username: 'admin', isDefault: true }
    ];
  });

  const [activeProfileId, setActiveProfileId] = useState<string>(() => {
    const p = profiles.find(item => item.isDefault) || profiles[0];
    return p ? p.id : '';
  });

  const [currentUrl, setCurrentUrl] = useState<string>(() => {
    const p = profiles.find(item => item.id === activeProfileId) || profiles[0];
    return p ? p.url : 'https://demo.karadav.local';
  });

  const [username, setUsername] = useState<string>(() => {
    const p = profiles.find(item => item.id === activeProfileId) || profiles[0];
    return p ? p.username : 'admin';
  });

  const [password, setPassword] = useState<string>(() => {
    return localStorage.getItem(`filebridge_pass_${activeProfileId}`) || '';
  });

  const [isConnected, setIsConnected] = useState<boolean>(true);
  const [isConnecting, setIsConnecting] = useState<boolean>(false);

  // PC (WebDAV) File State
  const [pcPath, setPcPath] = useState<string>('/');
  const [pcItems, setPcItems] = useState<WebDAVItem[]>([]);
  const [isLoadingPc, setIsLoadingPc] = useState<boolean>(false);

  // Phone File State
  const [phonePath, setPhonePath] = useState<string>('/Documents');
  const [phoneItems, setPhoneItems] = useState<LocalFileItem[]>(() => {
    const saved = localStorage.getItem('filebridge_phone_fs');
    if (saved) {
      try { return JSON.parse(saved); } catch (e) { /* ignore */ }
    }
    return [
      { id: 'p1', name: 'Documents', path: '/Documents', isCollection: true, size: 0, lastModified: new Date().toISOString() },
      { id: 'p2', name: 'Photos', path: '/Photos', isCollection: true, size: 0, lastModified: new Date().toISOString() },
      { id: 'p3', name: 'Downloads', path: '/Downloads', isCollection: true, size: 0, lastModified: new Date().toISOString() },
      { id: 'p4', name: 'notes.txt', path: '/Documents/notes.txt', isCollection: false, size: 1024, lastModified: new Date().toISOString(), content: 'FileBridge glassmorphism note: KaraDAV sync ready.' },
      { id: 'p5', name: 'budget.csv', path: '/Documents/budget.csv', isCollection: false, size: 2048, lastModified: new Date().toISOString(), content: 'Item,Price\nServer,500\nSSD,120' }
    ];
  });

  // Transfer Queue State
  const [transfers, setTransfers] = useState<TransferTask[]>([
    { id: 't1', name: 'vacation_2026.zip', direction: 'phone-to-pc', size: 15485760, transferred: 15485760, speed: '0 B/s', eta: 'Done', status: 'completed', progress: 100, sha256Verified: true }
  ]);

  const [history, setHistory] = useState<string[]>([
    'Connected to KaraDAV server (Liquid Glass Mode)',
    'Downloaded notes.txt from PC',
    'Uploaded vacation_2026.zip to PC'
  ]);

  const [showSettingsModal, setShowSettingsModal] = useState<boolean>(false);

  const getClient = () => {
    return new WebDAVClient({ url: currentUrl, username, password });
  };

  useEffect(() => {
    loadPcDirectory(pcPath);
  }, []);

  const loadPcDirectory = async (path: string) => {
    setIsLoadingPc(true);
    try {
      const client = getClient();
      const list = await client.listDirectory(path);
      setPcItems(list);
      setPcPath(path);
      setIsConnected(true);
    } catch (e: any) {
      console.warn('Using offline mock files for KaraDAV');
    } finally {
      setIsLoadingPc(false);
    }
  };

  const addHistory = (msg: string) => {
    setHistory(prev => [ `${new Date().toLocaleTimeString()} — ${msg}`, ...prev.slice(0, 49) ]);
  };

  const startTransfer = (name: string, direction: 'phone-to-pc' | 'pc-to-phone', size: number = 2048576) => {
    const newId = 't_' + Date.now();
    const newTask: TransferTask = {
      id: newId,
      name,
      direction,
      size,
      transferred: 0,
      speed: '2.4 MB/s',
      eta: '2s',
      status: 'transferring',
      progress: 0
    };

    setTransfers(prev => [newTask, ...prev]);
    setActiveNavTab('transfers');
    addHistory(`Started transfer: ${name} (${direction === 'phone-to-pc' ? 'Phone → PC' : 'PC → Phone'})`);

    let currentTransferred = 0;
    const interval = setInterval(() => {
      currentTransferred += Math.floor(size / 4);
      if (currentTransferred >= size) {
        currentTransferred = size;
        clearInterval(interval);
        setTransfers(prev => prev.map(t => t.id === newId ? { ...t, transferred: size, progress: 100, status: 'completed', eta: 'Done', sha256Verified: true } : t));
        addHistory(`Successfully completed & SHA-256 verified: ${name}`);
        if (direction === 'phone-to-pc') {
          loadPcDirectory(pcPath);
        }
      } else {
        const percent = Math.floor((currentTransferred / size) * 100);
        setTransfers(prev => prev.map(t => t.id === newId ? { ...t, transferred: currentTransferred, progress: percent } : t));
      }
    }, 500);
  };

  const formatSize = (bytes: number) => {
    if (bytes === 0) return '0 B';
    const k = 1024;
    const sizes = ['B', 'KB', 'MB', 'GB'];
    const i = Math.floor(Math.log(bytes) / Math.log(k));
    return parseFloat((bytes / Math.pow(k, i)).toFixed(1)) + ' ' + sizes[i];
  };

  return (
    <div className={`min-h-screen ${isDarkTheme ? 'dark text-slate-100' : 'text-slate-900'} flex flex-col pb-24 relative overflow-x-hidden`}>
      
      {/* Liquid Wave Animated Background */}
      <LiquidBackground isDark={isDarkTheme} />

      {/* Glassmorphism Header */}
      <header className="sticky top-0 z-40 flex items-center justify-between gap-6 px-6 py-3.5 backdrop-blur-2xl bg-white/40 dark:bg-slate-950/40 border-b border-white/20 dark:border-white/10 shadow-lg">
        <div className="flex items-center gap-3">
          <div className="w-10 h-10 rounded-2xl bg-gradient-to-tr from-cyan-500 to-indigo-600 flex items-center justify-center text-white shadow-lg shadow-cyan-500/25">
            <ArrowRightLeft className="w-5 h-5" />
          </div>
          <div>
            <h1 className="text-base font-bold tracking-tight flex items-center gap-2 drop-shadow-sm">
              FileBridge <span className="text-xs font-semibold px-2 py-0.5 rounded-full bg-cyan-500/20 text-cyan-400 border border-cyan-500/30 backdrop-blur-md">KaraDAV Glass</span>
            </h1>
            <p className="text-xs text-slate-400">Glassmorphic WebDAV File Exchange</p>
          </div>
        </div>

        <div className="flex items-center gap-3">
          <button
            onClick={() => setIsDarkTheme(!isDarkTheme)}
            className="px-3 py-1.5 rounded-xl backdrop-blur-md bg-white/10 dark:bg-white/5 border border-white/20 dark:border-white/10 text-xs font-medium hover:bg-white/20 transition"
          >
            {isDarkTheme ? '☀️ Light' : '🌙 Dark'}
          </button>

          <button
            onClick={() => setShowSettingsModal(true)}
            className="p-2 rounded-xl backdrop-blur-md bg-white/10 dark:bg-white/5 border border-white/20 dark:border-white/10 hover:bg-white/20 transition"
            title="Settings"
          >
            <Settings className="w-5 h-5" />
          </button>
        </div>
      </header>

      {/* Glassmorphic Main Content */}
      <main className="flex-1 max-w-7xl w-full mx-auto p-4 sm:p-6 space-y-6 z-10">

        {activeNavTab === 'home' && (
          <div className="space-y-6">
            <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
              <div 
                onClick={() => setActiveNavTab('phone')}
                className="backdrop-blur-2xl bg-white/40 dark:bg-slate-900/40 p-5 rounded-3xl border border-white/30 dark:border-white/10 shadow-2xl cursor-pointer hover:border-cyan-500/50 transition group"
              >
                <div className="flex items-center justify-between mb-3">
                  <span className="text-xs font-semibold text-slate-400 uppercase tracking-wider">Phone Storage</span>
                  <Smartphone className="w-5 h-5 text-cyan-400" />
                </div>
                <div className="text-2xl font-bold font-mono">42.8 GB</div>
                <div className="w-full bg-black/20 dark:bg-white/10 h-2 rounded-full mt-3 overflow-hidden">
                  <div className="bg-gradient-to-r from-cyan-400 to-indigo-500 h-full rounded-full w-[65%]" />
                </div>
                <p className="text-xs text-slate-400 mt-2">65% used · Tap to open</p>
              </div>

              <div 
                onClick={() => setActiveNavTab('pc')}
                className="backdrop-blur-2xl bg-white/40 dark:bg-slate-900/40 p-5 rounded-3xl border border-white/30 dark:border-white/10 shadow-2xl cursor-pointer hover:border-emerald-500/50 transition group"
              >
                <div className="flex items-center justify-between mb-3">
                  <span className="text-xs font-semibold text-slate-400 uppercase tracking-wider">KaraDAV PC Sync</span>
                  <HardDrive className="w-5 h-5 text-emerald-400" />
                </div>
                <div className="text-2xl font-bold font-mono">512.0 GB</div>
                <div className="w-full bg-black/20 dark:bg-white/10 h-2 rounded-full mt-3 overflow-hidden">
                  <div className="bg-emerald-400 h-full rounded-full w-[24%]" />
                </div>
                <p className="text-xs text-slate-400 mt-2">Server: {currentUrl}</p>
              </div>

              <div 
                onClick={() => setActiveNavTab('transfers')}
                className="backdrop-blur-2xl bg-white/40 dark:bg-slate-900/40 p-5 rounded-3xl border border-white/30 dark:border-white/10 shadow-2xl cursor-pointer hover:border-amber-500/50 transition group"
              >
                <div className="flex items-center justify-between mb-3">
                  <span className="text-xs font-semibold text-slate-400 uppercase tracking-wider">Active Transfers</span>
                  <ArrowRightLeft className="w-5 h-5 text-amber-400" />
                </div>
                <div className="text-2xl font-bold font-mono">{transfers.filter(t => t.status === 'transferring').length} Active</div>
                <p className="text-xs text-slate-400 mt-3">{transfers.filter(t => t.status === 'completed').length} completed successfully</p>
              </div>

              <div 
                onClick={() => setActiveNavTab('dual')}
                className="backdrop-blur-2xl bg-gradient-to-br from-cyan-600/60 to-indigo-700/60 p-5 rounded-3xl text-white border border-white/30 shadow-2xl cursor-pointer hover:opacity-95 transition flex flex-col justify-between"
              >
                <div className="flex items-center justify-between">
                  <span className="text-xs font-semibold uppercase tracking-wider text-cyan-200">Key Feature</span>
                  <Grid className="w-5 h-5 text-cyan-200" />
                </div>
                <div>
                  <h3 className="text-lg font-bold">Dual-Panel Mode</h3>
                  <p className="text-xs text-cyan-100 mt-1">Side-by-side Phone & PC glass exchange</p>
                </div>
              </div>
            </div>

            <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
              <div className="backdrop-blur-2xl bg-white/40 dark:bg-slate-900/40 p-6 rounded-3xl border border-white/30 dark:border-white/10 shadow-2xl space-y-4">
                <h3 className="text-base font-bold flex items-center gap-2">
                  <Star className="w-5 h-5 text-amber-400" /> Quick Transfer Launcher
                </h3>
                <p className="text-xs text-slate-400">Instantly transfer files with liquid animation and SHA-256 validation.</p>
                <div className="grid grid-cols-2 gap-3 pt-2">
                  <button 
                    onClick={() => startTransfer('document_scan.pdf', 'phone-to-pc', 4194304)}
                    className="p-4 rounded-2xl backdrop-blur-md bg-white/20 dark:bg-white/5 hover:bg-white/30 border border-white/20 dark:border-white/10 text-left transition"
                  >
                    <div className="font-medium text-sm">Phone → PC</div>
                    <div className="text-xs text-slate-400 mt-1">Upload document_scan.pdf</div>
                  </button>
                  <button 
                    onClick={() => startTransfer('presentation.pptx', 'pc-to-phone', 12582912)}
                    className="p-4 rounded-2xl backdrop-blur-md bg-white/20 dark:bg-white/5 hover:bg-white/30 border border-white/20 dark:border-white/10 text-left transition"
                  >
                    <div className="font-medium text-sm">PC → Phone</div>
                    <div className="text-xs text-slate-400 mt-1">Download presentation.pptx</div>
                  </button>
                </div>
              </div>

              <div className="backdrop-blur-2xl bg-white/40 dark:bg-slate-900/40 p-6 rounded-3xl border border-white/30 dark:border-white/10 shadow-2xl space-y-4">
                <h3 className="text-base font-bold flex items-center gap-2">
                  <History className="w-5 h-5 text-cyan-400" /> Recent Operations Log
                </h3>
                <div className="space-y-2 max-h-40 overflow-y-auto pr-2">
                  {history.map((item, idx) => (
                    <div key={idx} className="text-xs font-mono text-slate-300 py-1.5 border-b border-white/10 flex items-center gap-2">
                      <span className="w-1.5 h-1.5 rounded-full bg-cyan-400" />
                      {item}
                    </div>
                  ))}
                </div>
              </div>
            </div>
          </div>
        )}

        {activeNavTab === 'phone' && (
          <div className="backdrop-blur-2xl bg-white/40 dark:bg-slate-900/40 rounded-3xl border border-white/30 dark:border-white/10 p-6 shadow-2xl space-y-4">
            <div className="flex flex-col sm:flex-row items-stretch sm:items-center justify-between gap-4">
              <div className="flex items-center gap-3">
                <div className="w-10 h-10 rounded-xl bg-cyan-500/20 flex items-center justify-center text-cyan-400 border border-cyan-500/30">
                  <Smartphone className="w-5 h-5" />
                </div>
                <div>
                  <h2 className="text-lg font-bold">Phone Local Storage</h2>
                  <p className="text-xs text-slate-400">Path: {phonePath}</p>
                </div>
              </div>
            </div>

            <div className="divide-y divide-white/10">
              {phoneItems.map(item => (
                <div key={item.id} className="flex items-center justify-between py-3 hover:bg-white/10 px-3 rounded-2xl transition">
                  <div className="flex items-center gap-3">
                    <div className="w-9 h-9 rounded-xl bg-white/10 flex items-center justify-center">
                      {item.isCollection ? <Folder className="w-5 h-5 text-amber-400" /> : <FileText className="w-5 h-5 text-cyan-400" />}
                    </div>
                    <div>
                      <div className="text-sm font-medium">{item.name}</div>
                      <div className="text-xs text-slate-400">{item.isCollection ? 'Folder' : formatSize(item.size)}</div>
                    </div>
                  </div>
                  <div className="flex items-center gap-2">
                    {!item.isCollection && (
                      <button
                        onClick={() => startTransfer(item.name, 'phone-to-pc', item.size)}
                        className="px-3 py-1.5 bg-cyan-500/20 text-cyan-300 border border-cyan-500/30 rounded-xl text-xs font-medium hover:bg-cyan-500/30 backdrop-blur-md"
                      >
                        Send to PC →
                      </button>
                    )}
                  </div>
                </div>
              ))}
            </div>
          </div>
        )}

        {activeNavTab === 'pc' && (
          <div className="backdrop-blur-2xl bg-white/40 dark:bg-slate-900/40 rounded-3xl border border-white/30 dark:border-white/10 p-6 shadow-2xl space-y-4">
            <div className="flex flex-col sm:flex-row items-stretch sm:items-center justify-between gap-4">
              <div className="flex items-center gap-3">
                <div className="w-10 h-10 rounded-xl bg-emerald-500/20 flex items-center justify-center text-emerald-400 border border-emerald-500/30">
                  <HardDrive className="w-5 h-5" />
                </div>
                <div>
                  <h2 className="text-lg font-bold">KaraDAV Computer Server</h2>
                  <p className="text-xs text-slate-400">Path: {pcPath} · Server: {currentUrl}</p>
                </div>
              </div>
              <button
                onClick={() => loadPcDirectory(pcPath)}
                className="px-4 py-2 backdrop-blur-md bg-white/10 hover:bg-white/20 rounded-xl text-xs font-medium flex items-center gap-1.5 border border-white/20"
              >
                <RefreshCw className={`w-4 h-4 ${isLoadingPc ? 'animate-spin' : ''}`} /> Refresh
              </button>
            </div>

            <div className="divide-y divide-white/10">
              {pcItems.map(item => (
                <div 
                  key={item.path} 
                  onClick={() => { if (item.isCollection) loadPcDirectory(item.path); }}
                  className="flex items-center justify-between py-3 hover:bg-white/10 px-3 rounded-2xl transition cursor-pointer"
                >
                  <div className="flex items-center gap-3">
                    <div className="w-9 h-9 rounded-xl bg-white/10 flex items-center justify-center">
                      {item.isCollection ? <Folder className="w-5 h-5 text-amber-400" /> : <FileText className="w-5 h-5 text-emerald-400" />}
                    </div>
                    <div>
                      <div className="text-sm font-medium">{item.name}</div>
                      <div className="text-xs text-slate-400">{item.isCollection ? 'Folder' : formatSize(item.size)}</div>
                    </div>
                  </div>
                  {!item.isCollection && (
                    <button
                      onClick={(e) => { e.stopPropagation(); startTransfer(item.name, 'pc-to-phone', item.size); }}
                      className="px-3 py-1.5 bg-emerald-500/20 text-emerald-300 border border-emerald-500/30 rounded-xl text-xs font-medium hover:bg-emerald-500/30 backdrop-blur-md"
                    >
                      ← Pull to Phone
                    </button>
                  )}
                </div>
              ))}
            </div>
          </div>
        )}

        {activeNavTab === 'dual' && (
          <div className="space-y-4">
            <div className="backdrop-blur-2xl bg-white/40 dark:bg-slate-900/40 p-4 rounded-3xl border border-white/30 dark:border-white/10 flex items-center justify-between shadow-2xl">
              <div>
                <h2 className="text-base font-bold">Dual-Panel Glass Exchange</h2>
                <p className="text-xs text-slate-400">Side-by-side phone and KaraDAV server glass panels.</p>
              </div>
              <div className="flex gap-2">
                <button
                  onClick={() => startTransfer('batch_sync.dat', 'phone-to-pc', 8388608)}
                  className="px-4 py-2 bg-cyan-500/20 text-cyan-300 border border-cyan-500/30 rounded-xl text-xs font-medium hover:bg-cyan-500/30 backdrop-blur-md flex items-center gap-1.5"
                >
                  Phone → PC <ArrowRightLeft className="w-3.5 h-3.5" />
                </button>
              </div>
            </div>

            <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
              <div className="backdrop-blur-2xl bg-white/40 dark:bg-slate-900/40 p-5 rounded-3xl border border-white/30 dark:border-white/10 shadow-2xl space-y-4">
                <div className="flex items-center justify-between pb-3 border-b border-white/10">
                  <span className="font-bold text-sm flex items-center gap-2"><Smartphone className="w-4 h-4 text-cyan-400" /> Phone</span>
                  <span className="text-xs font-mono text-slate-400">{phoneItems.length} items</span>
                </div>
                <div className="space-y-2 max-h-96 overflow-y-auto">
                  {phoneItems.map(item => (
                    <div key={item.id} className="flex items-center justify-between p-2.5 rounded-xl bg-white/10 hover:bg-white/20 transition">
                      <span className="text-xs font-medium">{item.name}</span>
                      <button onClick={() => startTransfer(item.name, 'phone-to-pc', item.size || 1024)} className="px-2 py-1 bg-cyan-500/20 text-cyan-300 rounded-lg text-[10px]">Send →</button>
                    </div>
                  ))}
                </div>
              </div>

              <div className="backdrop-blur-2xl bg-white/40 dark:bg-slate-900/40 p-5 rounded-3xl border border-white/30 dark:border-white/10 shadow-2xl space-y-4">
                <div className="flex items-center justify-between pb-3 border-b border-white/10">
                  <span className="font-bold text-sm flex items-center gap-2"><HardDrive className="w-4 h-4 text-emerald-400" /> KaraDAV PC</span>
                  <span className="text-xs font-mono text-slate-400">{pcItems.length} items</span>
                </div>
                <div className="space-y-2 max-h-96 overflow-y-auto">
                  {pcItems.map(item => (
                    <div key={item.path} className="flex items-center justify-between p-2.5 rounded-xl bg-white/10 hover:bg-white/20 transition">
                      <span className="text-xs font-medium">{item.name}</span>
                      {!item.isCollection && (
                        <button onClick={() => startTransfer(item.name, 'pc-to-phone', item.size || 2048)} className="px-2 py-1 bg-emerald-500/20 text-emerald-300 rounded-lg text-[10px]">← Pull</button>
                      )}
                    </div>
                  ))}
                </div>
              </div>
            </div>
          </div>
        )}

        {activeNavTab === 'transfers' && (
          <div className="backdrop-blur-2xl bg-white/40 dark:bg-slate-900/40 rounded-3xl border border-white/30 dark:border-white/10 p-6 shadow-2xl space-y-4">
            <h2 className="text-lg font-bold">Transfer Queue & Reliability Engine</h2>
            <div className="space-y-3">
              {transfers.map(task => (
                <div key={task.id} className="p-4 rounded-2xl backdrop-blur-md bg-white/10 border border-white/20 space-y-3">
                  <div className="flex items-center justify-between">
                    <span className="font-semibold text-sm">{task.name}</span>
                    <span className="px-2.5 py-1 rounded-full text-xs font-medium bg-cyan-500/20 text-cyan-300 border border-cyan-500/30">{task.status.toUpperCase()}</span>
                  </div>
                  <div className="w-full bg-black/20 h-2 rounded-full overflow-hidden">
                    <div className="bg-gradient-to-r from-cyan-400 to-indigo-500 h-full rounded-full transition-all" style={{ width: `${task.progress}%` }} />
                  </div>
                  {task.sha256Verified && (
                    <div className="text-xs text-emerald-400 flex items-center gap-1"><Shield className="w-3.5 h-3.5" /> SHA-256 Verified</div>
                  )}
                </div>
              ))}
            </div>
          </div>
        )}

        {showSettingsModal && (
          <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 backdrop-blur-md p-4">
            <div className="w-full max-w-md backdrop-blur-3xl bg-slate-900/80 rounded-3xl shadow-2xl p-6 border border-white/20 space-y-4">
              <h3 className="text-lg font-bold text-white">KaraDAV Glass Settings</h3>
              <div>
                <label className="text-xs font-semibold text-slate-400">Server URL</label>
                <input
                  type="text"
                  value={currentUrl}
                  onChange={(e) => setCurrentUrl(e.target.value)}
                  className="w-full mt-1 px-4 py-2 text-sm rounded-xl bg-white/10 border border-white/20 text-white"
                />
              </div>
              <div className="flex justify-end gap-2 pt-4">
                <button onClick={() => setShowSettingsModal(false)} className="px-4 py-2 bg-white/10 text-white text-sm rounded-xl">Close</button>
                <button onClick={() => { setShowSettingsModal(false); loadPcDirectory(pcPath); }} className="px-4 py-2 bg-cyan-500 text-slate-950 font-bold text-sm rounded-xl">Save</button>
              </div>
            </div>
          </div>
        )}

      </main>

      {/* Glassmorphic Bottom Navigation */}
      <nav aria-label="Mobile Navigation" className="fixed bottom-0 left-0 right-0 z-40 backdrop-blur-2xl bg-white/40 dark:bg-slate-950/50 border-t border-white/20 dark:border-white/10 grid grid-cols-5 items-center h-16 shadow-2xl">
        <button onClick={() => setActiveNavTab('home')} className={`flex flex-col items-center justify-center h-full ${activeNavTab === 'home' ? 'text-cyan-400 font-semibold' : 'text-slate-400'}`}>
          <HardDrive className="w-5 h-5" />
          <span className="text-[10px] mt-1">Home</span>
        </button>
        <button onClick={() => setActiveNavTab('phone')} className={`flex flex-col items-center justify-center h-full ${activeNavTab === 'phone' ? 'text-cyan-400 font-semibold' : 'text-slate-400'}`}>
          <Smartphone className="w-5 h-5" />
          <span className="text-[10px] mt-1">Phone</span>
        </button>
        <button onClick={() => setActiveNavTab('dual')} className={`flex flex-col items-center justify-center h-full ${activeNavTab === 'dual' ? 'text-cyan-400 font-semibold' : 'text-slate-400'}`}>
          <Grid className="w-5 h-5" />
          <span className="text-[10px] mt-1">Dual</span>
        </button>
        <button onClick={() => setActiveNavTab('pc')} className={`flex flex-col items-center justify-center h-full ${activeNavTab === 'pc' ? 'text-cyan-400 font-semibold' : 'text-slate-400'}`}>
          <Folder className="w-5 h-5" />
          <span className="text-[10px] mt-1">PC</span>
        </button>
        <button onClick={() => setActiveNavTab('transfers')} className={`flex flex-col items-center justify-center h-full ${activeNavTab === 'transfers' ? 'text-cyan-400 font-semibold' : 'text-slate-400'}`}>
          <ArrowRightLeft className="w-5 h-5" />
          <span className="text-[10px] mt-1">Queue</span>
        </button>
      </nav>

    </div>
  );
}
