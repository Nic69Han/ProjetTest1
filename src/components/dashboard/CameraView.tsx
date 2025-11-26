import { useRef, useEffect, useState } from 'react';
import { Stage, Layer, Rect, Circle, Text, Group } from 'react-konva';
import { Card, CardHeader, CardTitle, Badge } from '../ui';
import { useAppStore } from '../../store/appStore';
import { Camera, Maximize2 } from 'lucide-react';

export function CameraView() {
  const { mode, productionConfig, draftConfig, isLive } = useAppStore();
  const containerRef = useRef<HTMLDivElement>(null);
  const [dimensions, setDimensions] = useState({ width: 640, height: 480 });

  const config = mode === 'production' ? productionConfig : draftConfig;
  const zones = config?.zones || [];

  useEffect(() => {
    const updateDimensions = () => {
      if (containerRef.current) {
        const width = containerRef.current.offsetWidth;
        const height = Math.min(width * 0.75, 480);
        setDimensions({ width, height });
      }
    };

    updateDimensions();
    window.addEventListener('resize', updateDimensions);
    return () => window.removeEventListener('resize', updateDimensions);
  }, []);

  return (
    <Card className="h-full">
      <CardHeader>
        <div className="flex items-center gap-2">
          <Camera className="w-5 h-5 text-slate-400" />
          <CardTitle>Vue Caméra</CardTitle>
        </div>
        <div className="flex items-center gap-2">
          {isLive && (
            <Badge variant="success" size="sm">
              <span className="w-1.5 h-1.5 bg-green-400 rounded-full animate-pulse mr-1" />
              LIVE
            </Badge>
          )}
          <button className="p-1.5 text-slate-400 hover:text-white transition-colors">
            <Maximize2 className="w-4 h-4" />
          </button>
        </div>
      </CardHeader>

      <div ref={containerRef} className="p-4">
        <div className="bg-slate-900 rounded-lg overflow-hidden relative">
          {/* Simulated camera feed with placeholder */}
          <div
            className="bg-gradient-to-br from-slate-800 to-slate-900 flex items-center justify-center"
            style={{ width: dimensions.width, height: dimensions.height }}
          >
            {/* Bottle shape simulation */}
            <svg
              width={dimensions.width * 0.4}
              height={dimensions.height * 0.85}
              viewBox="0 0 100 200"
              className="opacity-60"
            >
              {/* Bottle body */}
              <path
                d="M35 40 L35 180 Q35 190 50 190 Q65 190 65 180 L65 40 Q65 30 55 25 L55 10 Q55 5 50 5 Q45 5 45 10 L45 25 Q35 30 35 40"
                fill="none"
                stroke="#4ade80"
                strokeWidth="2"
              />
              {/* Cap */}
              <rect x="42" y="0" width="16" height="8" rx="2" fill="#4ade80" />
              {/* Liquid level */}
              <rect x="36" y="60" width="28" height="120" fill="#3b82f620" />
              {/* Label area */}
              <rect
                x="38"
                y="80"
                width="24"
                height="50"
                fill="none"
                stroke="#3b82f6"
                strokeWidth="1"
                strokeDasharray="4 2"
              />
            </svg>
          </div>

          {/* Overlay zones using Konva */}
          <div className="absolute inset-0" style={{ pointerEvents: 'none' }}>
            <Stage width={dimensions.width} height={dimensions.height}>
              <Layer>
                {zones.map((zone) => (
                  <Group key={zone.id}>
                    {zone.type === 'rectangle' && (
                      <>
                        <Rect
                          x={zone.coordinates.x}
                          y={zone.coordinates.y}
                          width={zone.coordinates.width || 100}
                          height={zone.coordinates.height || 50}
                          stroke={zone.color}
                          strokeWidth={2}
                          fill={`${zone.color}20`}
                          dash={zone.enabled ? undefined : [5, 5]}
                        />
                        <Text
                          x={zone.coordinates.x}
                          y={zone.coordinates.y - 16}
                          text={zone.name}
                          fontSize={11}
                          fill={zone.color}
                        />
                      </>
                    )}
                    {zone.type === 'circle' && (
                      <>
                        <Circle
                          x={zone.coordinates.x}
                          y={zone.coordinates.y}
                          radius={zone.coordinates.radius || 30}
                          stroke={zone.color}
                          strokeWidth={2}
                          fill={`${zone.color}20`}
                        />
                        <Text
                          x={zone.coordinates.x - 30}
                          y={zone.coordinates.y - (zone.coordinates.radius || 30) - 16}
                          text={zone.name}
                          fontSize={11}
                          fill={zone.color}
                        />
                      </>
                    )}
                  </Group>
                ))}
              </Layer>
            </Stage>
          </div>
        </div>
      </div>
    </Card>
  );
}

