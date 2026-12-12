import React, { useState } from 'react';
import { Check, Copy, FileCode2 } from 'lucide-react';
import { PROJECT_FILES, ProjectFileEntry } from '../data/projectFiles';

interface ProjectExplorerProps {
  initialFileId?: string;
}

const GROUPS: ProjectFileEntry['group'][] = [
  'CI / Gradle',
  'Kotlin',
  'XML и манифест',
  'Тесты и документация',
];

export const ProjectExplorer: React.FC<ProjectExplorerProps> = ({
  initialFileId = 'workflow',
}) => {
  const [selectedId, setSelectedId] = useState<string>(initialFileId);
  const [copied, setCopied] = useState(false);

  const selectedFile =
    PROJECT_FILES.find((file) => file.id === selectedId) ?? PROJECT_FILES[0];

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(selectedFile.content);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1800);
    } catch {
      setCopied(false);
    }
  };

  return (
    <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
      {/* File Tree Sidebar */}
      <aside className="lg:col-span-4 rounded-xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-4">
        <div className="mb-3 pb-3 border-b border-slate-100 dark:border-slate-800">
          <h2 className="text-sm font-semibold text-slate-900 dark:text-slate-100">
            Файлы Android-проекта
          </h2>
          <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
            Файлов в проекте: {PROJECT_FILES.length} · Kotlin + XML + CI
          </p>
        </div>

        <div className="space-y-4 max-h-[600px] overflow-y-auto pr-1">
          {GROUPS.map((group) => {
            const items = PROJECT_FILES.filter((f) => f.group === group);
            return (
              <div key={group}>
                <div className="text-xs font-semibold text-slate-500 dark:text-slate-400 mb-1.5 px-2">
                  {group}
                </div>
                <div className="space-y-0.5">
                  {items.map((file) => {
                    const active = file.id === selectedFile.id;
                    const shortName = file.path.split('/').pop() ?? file.path;
                    return (
                      <button
                        key={file.id}
                        type="button"
                        onClick={() => setSelectedId(file.id)}
                        className={`w-full text-left px-2.5 py-2 rounded-lg transition-colors flex items-start gap-2 ${
                          active
                            ? 'bg-blue-50 dark:bg-blue-950/60 text-blue-800 dark:text-blue-200'
                            : 'text-slate-700 dark:text-slate-300 hover:bg-slate-100 dark:hover:bg-slate-800/70'
                        }`}
                      >
                        <FileCode2 className="w-4 h-4 shrink-0 mt-0.5 opacity-70" />
                        <div className="min-w-0 flex-1">
                          <div className="text-xs font-mono font-medium truncate">
                            {shortName}
                          </div>
                          <div className="text-[11px] text-slate-500 dark:text-slate-400 truncate mt-0.5">
                            {file.summary}
                          </div>
                        </div>
                      </button>
                    );
                  })}
                </div>
              </div>
            );
          })}
        </div>
      </aside>

      {/* Code Viewer */}
      <section className="lg:col-span-8 rounded-xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 overflow-hidden">
        <div className="flex flex-wrap items-center justify-between gap-3 px-4 py-3 border-b border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950/60">
          <div className="min-w-0">
            <div className="text-xs font-mono font-semibold text-slate-900 dark:text-slate-100 truncate">
              {selectedFile.path}
            </div>
            <div className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
              {selectedFile.summary}
            </div>
          </div>

          <button
            type="button"
            onClick={handleCopy}
            className="px-3 py-1.5 rounded-lg border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-900 text-xs font-medium text-slate-700 dark:text-slate-200 hover:bg-slate-50 dark:hover:bg-slate-800 transition-colors flex items-center gap-1.5 whitespace-nowrap shrink-0"
          >
            {copied ? (
              <>
                <Check className="w-3.5 h-3.5 text-emerald-600" />
                <span>Скопировано</span>
              </>
            ) : (
              <>
                <Copy className="w-3.5 h-3.5" />
                <span>Копировать</span>
              </>
            )}
          </button>
        </div>

        <pre className="p-4 text-xs leading-relaxed font-mono text-slate-800 dark:text-slate-200 overflow-x-auto max-h-[600px] overflow-y-auto bg-white dark:bg-[#0B1120]">
          <code>{selectedFile.content}</code>
        </pre>
      </section>
    </div>
  );
};
