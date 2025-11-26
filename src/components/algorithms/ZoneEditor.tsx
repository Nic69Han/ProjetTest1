import { useRef, useEffect, useState, useCallback } from 'react';
import { Stage, Layer, Rect, Circle, Ellipse, Line, Transformer, Group, Text } from 'react-konva';
import type Konva from 'konva';
import { useAlgorithmStore } from '../../store/algorithmStore';
import type { InspectionZone, ZoneShape } from '../../types/algorithms';

interface ZoneEditorProps {
  imageUrl?: string;
  width?: number;
  height?: number;
}

export function ZoneEditor({ imageUrl, width = 1280, height = 960 }: ZoneEditorProps) {
  const stageRef = useRef<Konva.Stage>(null);
  const transformerRef = useRef<Konva.Transformer>(null);
  const [image, setImage] = useState<HTMLImageElement | null>(null);
  
  const {
    zones, selectedZoneId, editMode, createShape, zoomLevel, panOffset,
    showGrid, gridSize, showZoneLabels, highlightOverlaps,
    selectZone, addZone, updateZoneGeometry, getOverlappingZones,
  } = useAlgorithmStore();

  // Load image
  useEffect(() => {
    if (imageUrl) {
      const img = new Image();
      img.src = imageUrl;
      img.onload = () => setImage(img);
    }
  }, [imageUrl]);

  // Update transformer
  useEffect(() => {
    if (transformerRef.current && stageRef.current) {
      const selectedNode = stageRef.current.findOne(`#zone-${selectedZoneId}`);
      if (selectedNode && editMode === 'select') {
        transformerRef.current.nodes([selectedNode]);
        transformerRef.current.getLayer()?.batchDraw();
      } else {
        transformerRef.current.nodes([]);
      }
    }
  }, [selectedZoneId, editMode]);

  const handleStageClick = useCallback((e: Konva.KonvaEventObject<MouseEvent>) => {
    if (e.target === e.target.getStage()) {
      selectZone(null);
    }
  }, [selectZone]);

  const handleStageMouseDown = useCallback((e: Konva.KonvaEventObject<MouseEvent>) => {
    if (editMode !== 'create') return;
    const stage = e.target.getStage();
    if (!stage) return;
    const pos = stage.getPointerPosition();
    if (!pos) return;

    const x = (pos.x - panOffset.x) / zoomLevel;
    const y = (pos.y - panOffset.y) / zoomLevel;

    addZone({
      name: `Zone ${zones.length + 1}`,
      shape: createShape,
      type: 'static',
      geometry: { x, y, width: 100, height: 100, radius: 50 },
      color: getRandomColor(),
      enabled: true,
    });
  }, [editMode, createShape, zones.length, panOffset, zoomLevel, addZone]);

  const getRandomColor = () => {
    const colors = ['#3b82f6', '#10b981', '#f59e0b', '#ef4444', '#8b5cf6', '#ec4899', '#06b6d4'];
    return colors[Math.floor(Math.random() * colors.length)];
  };

  const renderZone = (zone: InspectionZone) => {
    const isSelected = zone.id === selectedZoneId;
    const overlaps = highlightOverlaps ? getOverlappingZones(zone.id) : [];
    const hasOverlap = overlaps.length > 0;
    const { x = 0, y = 0, width: w = 100, height: h = 100, radius = 50, points = [] } = zone.geometry;
    const strokeWidth = isSelected ? 3 : 2;
    const opacity = zone.enabled ? 0.3 : 0.1;

    const commonProps = {
      id: `zone-${zone.id}`,
      draggable: editMode === 'select' || editMode === 'move',
      onClick: () => selectZone(zone.id),
      onDragEnd: (e: Konva.KonvaEventObject<DragEvent>) => {
        updateZoneGeometry(zone.id, { x: e.target.x(), y: e.target.y() });
      },
      onTransformEnd: (e: Konva.KonvaEventObject<Event>) => {
        const node = e.target;
        const scaleX = node.scaleX();
        const scaleY = node.scaleY();
        node.scaleX(1);
        node.scaleY(1);
        updateZoneGeometry(zone.id, {
          x: node.x(), y: node.y(),
          width: Math.max(5, node.width() * scaleX),
          height: Math.max(5, node.height() * scaleY),
        });
      },
    };

    return (
      <Group key={zone.id}>
        {zone.shape === 'rectangle' && (
          <Rect {...commonProps} x={x} y={y} width={w} height={h}
            fill={zone.color} opacity={opacity}
            stroke={hasOverlap ? '#f59e0b' : zone.color} strokeWidth={strokeWidth}
          />
        )}
        {zone.shape === 'circle' && (
          <Circle {...commonProps} x={x + radius} y={y + radius} radius={radius}
            fill={zone.color} opacity={opacity}
            stroke={hasOverlap ? '#f59e0b' : zone.color} strokeWidth={strokeWidth}
          />
        )}
        {zone.shape === 'ellipse' && (
          <Ellipse {...commonProps} x={x + w / 2} y={y + h / 2} radiusX={w / 2} radiusY={h / 2}
            fill={zone.color} opacity={opacity}
            stroke={hasOverlap ? '#f59e0b' : zone.color} strokeWidth={strokeWidth}
          />
        )}
        {zone.shape === 'polygon' && points.length >= 6 && (
          <Line {...commonProps} points={points} closed fill={zone.color} opacity={opacity}
            stroke={hasOverlap ? '#f59e0b' : zone.color} strokeWidth={strokeWidth}
          />
        )}
        {showZoneLabels && (
          <Text x={x} y={y - 20} text={zone.name} fill={zone.color} fontSize={12} fontStyle="bold" />
        )}
      </Group>
    );
  };

  const renderGrid = () => {
    if (!showGrid) return null;
    const lines = [];
    for (let i = 0; i <= width / gridSize; i++) {
      lines.push(<Line key={`v-${i}`} points={[i * gridSize, 0, i * gridSize, height]} stroke="#334155" strokeWidth={0.5} />);
    }
    for (let i = 0; i <= height / gridSize; i++) {
      lines.push(<Line key={`h-${i}`} points={[0, i * gridSize, width, i * gridSize]} stroke="#334155" strokeWidth={0.5} />);
    }
    return <>{lines}</>;
  };

  return (
    <div className="relative bg-slate-900 rounded-lg overflow-hidden">
      <Stage ref={stageRef} width={width} height={height}
        scaleX={zoomLevel} scaleY={zoomLevel} x={panOffset.x} y={panOffset.y}
        onClick={handleStageClick} onMouseDown={handleStageMouseDown}
      >
        <Layer>
          {renderGrid()}
          {image && <Rect x={0} y={0} width={width} height={height} fillPatternImage={image} fillPatternScale={{ x: width / image.width, y: height / image.height }} />}
          {zones.sort((a, b) => a.executionOrder - b.executionOrder).map(renderZone)}
          <Transformer ref={transformerRef} boundBoxFunc={(oldBox, newBox) => {
            if (newBox.width < 5 || newBox.height < 5) return oldBox;
            return newBox;
          }} />
        </Layer>
      </Stage>
    </div>
  );
}

