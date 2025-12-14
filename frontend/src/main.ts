// Ensure Zone.js is loaded for Angular change detection in dev server builds
import 'zone.js';
import { bootstrapApplication } from '@angular/platform-browser';
import { Component } from '@angular/core';
import { CommonModule, NgFor } from '@angular/common';
import { FormsModule } from '@angular/forms';

@Component({
  selector: 'app-root',
  standalone: true,
  template: `
  <h1>Oracle CDC demo</h1>
  <section style="display:flex;gap:16px;align-items:flex-end;flex-wrap:wrap">
    <label>ID <input type="number" [(ngModel)]="id"></label>
    <label>Name <input type="text" [(ngModel)]="name"></label>
    <label>Email <input type="email" [(ngModel)]="email"></label>
    <button (click)="create()">Create in DB1</button>
  </section>
  <div style="margin-top:16px">
    <button (click)="load()">Refresh Lists</button>
  </div>
  <div style="display:flex; gap:32px; margin-top:16px">
    <div>
      <h3>DB1 Customers</h3>
      <ul>
        <li *ngFor="let c of db1">{{c.id}} - {{c.name}} ({{c.email||'—'}})</li>
      </ul>
    </div>
    <div>
      <h3>DB2 Customers</h3>
      <ul>
        <li *ngFor="let c of db2">{{c.id}} - {{c.name}} ({{c.email||'—'}})</li>
      </ul>
    </div>
  </div>
  `,
  imports: [CommonModule, FormsModule, NgFor]
})
class AppComponent {
  id?: number;
  name = '';
  email = '';
  db1: any[] = [];
  db2: any[] = [];

  private base = '/api';

  private async fetchJsonSafe(url: string) {
    const resp = await fetch(url);
    const text = await resp.text();
    if (!resp.ok) {
      // Try to parse error JSON if any; otherwise throw text
      try {
        const err = JSON.parse(text);
        throw new Error(err?.message || resp.statusText);
      } catch {
        throw new Error(text || `${resp.status} ${resp.statusText}`);
      }
    }
    try {
      return JSON.parse(text);
    } catch (e) {
      throw new Error('Server returned invalid JSON');
    }
  }

  async create() {
    if (!this.id || !this.name) return;
    try {
      const resp = await fetch(`${this.base}/customers`, {
        method: 'POST', headers: {'Content-Type':'application/json'},
        body: JSON.stringify({id: this.id, name: this.name, email: this.email||null})
      });
      if (!resp.ok) {
        const txt = await resp.text();
        try {
          const err = JSON.parse(txt);
          alert(`Create failed: ${err.message || resp.statusText}`);
        } catch {
          alert(`Create failed: ${txt || resp.status} ${resp.statusText}`);
        }
        return;
      }
      await this.load();
    } catch (e: any) {
      console.error('Create error', e);
      alert(`Create error: ${e?.message || e}`);
    }
  }

  async load() {
    try {
      this.db1 = await this.fetchJsonSafe(`${this.base}/customers/db1`);
    } catch (e) {
      console.error('Failed to load DB1 customers', e);
      this.db1 = [];
    }
    try {
      this.db2 = await this.fetchJsonSafe(`${this.base}/customers/db2`);
    } catch (e) {
      console.error('Failed to load DB2 customers', e);
      this.db2 = [];
    }
  }

  constructor() { this.load(); }
}

bootstrapApplication(AppComponent);
