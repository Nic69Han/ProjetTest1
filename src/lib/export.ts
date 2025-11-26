import type { ProductionStats } from '../types';
import type { InspectionEvent } from '../hooks';

// Export CSV
export function exportToCSV(data: Record<string, unknown>[], filename: string) {
  if (data.length === 0) return;

  const headers = Object.keys(data[0]);
  const csvContent = [
    headers.join(';'),
    ...data.map((row) =>
      headers.map((header) => {
        const value = row[header];
        if (value instanceof Date) {
          return value.toISOString();
        }
        if (typeof value === 'object') {
          return JSON.stringify(value);
        }
        return String(value ?? '');
      }).join(';')
    ),
  ].join('\n');

  downloadFile(csvContent, `${filename}.csv`, 'text/csv;charset=utf-8');
}

// Export JSON
export function exportToJSON(data: unknown, filename: string) {
  const jsonContent = JSON.stringify(data, null, 2);
  downloadFile(jsonContent, `${filename}.json`, 'application/json');
}

// Export des statistiques
export function exportStats(stats: ProductionStats) {
  const data = {
    exportDate: new Date().toISOString(),
    summary: {
      totalInspected: stats.totalInspected,
      passed: stats.passed,
      failed: stats.failed,
      passRate: `${stats.passRate.toFixed(2)}%`,
      uptime: `${stats.uptime.toFixed(2)}%`,
    },
    cadence: {
      current: stats.currentCadence,
      average: stats.averageCadence,
      peak: stats.peakCadence,
    },
    hourlyData: stats.lastHourStats,
  };

  exportToJSON(data, `stats-${formatDateForFilename(new Date())}`);
}

// Export de l'historique des inspections
export function exportHistory(history: InspectionEvent[]) {
  const data = history.map((event) => ({
    id: event.id,
    timestamp: event.timestamp.toISOString(),
    articleId: event.articleId,
    articleName: event.articleName,
    passed: event.passed ? 'OUI' : 'NON',
    zones: event.zones.length,
    defects: event.zones.filter((z) => !z.passed).map((z) => z.defectType).join(', '),
    processingTimeMs: event.processingTimeMs.toFixed(1),
  }));

  exportToCSV(data, `history-${formatDateForFilename(new Date())}`);
}

// Générer un rapport PDF (version simplifiée en HTML)
export function generateReport(stats: ProductionStats, history: InspectionEvent[]) {
  const html = `
<!DOCTYPE html>
<html lang="fr">
<head>
  <meta charset="UTF-8">
  <title>Rapport d'Inspection - ${new Date().toLocaleDateString('fr-FR')}</title>
  <style>
    body { font-family: Arial, sans-serif; padding: 40px; max-width: 800px; margin: 0 auto; }
    h1 { color: #1e40af; border-bottom: 2px solid #1e40af; padding-bottom: 10px; }
    h2 { color: #374151; margin-top: 30px; }
    .stat-grid { display: grid; grid-template-columns: repeat(3, 1fr); gap: 20px; margin: 20px 0; }
    .stat-card { background: #f3f4f6; padding: 20px; border-radius: 8px; text-align: center; }
    .stat-value { font-size: 2em; font-weight: bold; color: #1e40af; }
    .stat-label { color: #6b7280; margin-top: 5px; }
    table { width: 100%; border-collapse: collapse; margin-top: 20px; }
    th, td { padding: 12px; text-align: left; border-bottom: 1px solid #e5e7eb; }
    th { background: #f3f4f6; font-weight: 600; }
    .passed { color: #059669; }
    .failed { color: #dc2626; }
    .footer { margin-top: 40px; padding-top: 20px; border-top: 1px solid #e5e7eb; color: #6b7280; font-size: 12px; }
  </style>
</head>
<body>
  <h1>📊 Rapport d'Inspection Vision</h1>
  <p>Généré le ${new Date().toLocaleString('fr-FR')}</p>
  
  <h2>Résumé des Performances</h2>
  <div class="stat-grid">
    <div class="stat-card">
      <div class="stat-value">${stats.totalInspected.toLocaleString()}</div>
      <div class="stat-label">Total Inspecté</div>
    </div>
    <div class="stat-card">
      <div class="stat-value passed">${stats.passRate.toFixed(1)}%</div>
      <div class="stat-label">Taux de Conformité</div>
    </div>
    <div class="stat-card">
      <div class="stat-value">${stats.averageCadence}/min</div>
      <div class="stat-label">Cadence Moyenne</div>
    </div>
  </div>
  
  <h2>Dernières Inspections</h2>
  <table>
    <thead>
      <tr>
        <th>Heure</th>
        <th>Article</th>
        <th>Statut</th>
        <th>Défaut</th>
      </tr>
    </thead>
    <tbody>
      ${history.slice(0, 20).map((e) => `
        <tr>
          <td>${e.timestamp.toLocaleTimeString('fr-FR')}</td>
          <td>${e.articleName}</td>
          <td class="${e.passed ? 'passed' : 'failed'}">${e.passed ? 'Conforme' : 'Défaut'}</td>
          <td>${e.zones.filter((z) => !z.passed).map((z) => z.defectType).join(', ') || '-'}</td>
        </tr>
      `).join('')}
    </tbody>
  </table>
  
  <div class="footer">
    <p>Vision Inspector - Rapport automatique</p>
  </div>
</body>
</html>`;

  // Ouvrir dans un nouvel onglet pour impression
  const blob = new Blob([html], { type: 'text/html' });
  const url = URL.createObjectURL(blob);
  window.open(url, '_blank');
}

// Helpers
function downloadFile(content: string, filename: string, mimeType: string) {
  const blob = new Blob([content], { type: mimeType });
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  document.body.appendChild(link);
  link.click();
  document.body.removeChild(link);
  URL.revokeObjectURL(url);
}

function formatDateForFilename(date: Date): string {
  return date.toISOString().slice(0, 10);
}

