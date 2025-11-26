// ============================================================================
// Types d'algorithmes de vision industrielle
// Inspiré de HALCON, AURORA VISION, COGNEX, KEYENCE
// ============================================================================

// Catégories d'algorithmes
export type AlgorithmCategory =
  | 'measurement'      // Mesures dimensionnelles
  | 'presence'         // Détection de présence/absence
  | 'pattern'          // Pattern matching / Template matching
  | 'ocr'              // Reconnaissance de caractères
  | 'barcode'          // Codes-barres et QR codes
  | 'blob'             // Analyse de blobs
  | 'edge'             // Détection de contours
  | 'color'            // Analyse colorimétrique
  | 'shape'            // Analyse de formes
  | 'defect'           // Détection de défauts
  | 'identification'   // Identification (blasons, logos, etc.)
  | 'calibration';     // Calibration et transformations

// Types d'algorithmes disponibles
export type AlgorithmType =
  // === MESURES ===
  | 'measure_distance'           // Distance entre deux points
  | 'measure_diameter'           // Diamètre (cercle)
  | 'measure_radius'             // Rayon
  | 'measure_angle'              // Angle entre lignes
  | 'measure_width'              // Largeur
  | 'measure_height'             // Hauteur
  | 'measure_area'               // Surface
  | 'measure_perimeter'          // Périmètre
  | 'measure_roundness'          // Circularité
  | 'measure_rectangularity'     // Rectangularité
  | 'measure_position'           // Position X, Y
  | 'measure_gap'                // Écart / Gap entre éléments
  | 'measure_concentricity'      // Concentricité
  | 'measure_parallelism'        // Parallélisme
  | 'measure_perpendicularity'   // Perpendicularité
  | 'measure_symmetry'           // Symétrie
  | 'measure_ovality'            // Ovalité
  | 'measure_thickness'          // Épaisseur

  // === PRÉSENCE / ABSENCE ===
  | 'presence_object'            // Objet présent/absent
  | 'presence_feature'           // Caractéristique présente
  | 'presence_label'             // Étiquette présente
  | 'presence_cap'               // Bouchon présent
  | 'presence_seal'              // Opercule/joint présent
  | 'presence_print'             // Impression présente
  | 'presence_marking'           // Marquage présent

  // === PATTERN MATCHING ===
  | 'pattern_template'           // Template matching classique
  | 'pattern_shape'              // Shape-based matching (HALCON)
  | 'pattern_ncc'                // Normalized Cross Correlation
  | 'pattern_geometric'          // Correspondance géométrique
  | 'pattern_deformable'         // Matching déformable
  | 'pattern_multi_scale'        // Multi-échelle
  | 'pattern_rotation_invariant' // Invariant en rotation

  // === OCR / OCV ===
  | 'ocr_text'                   // Reconnaissance de texte
  | 'ocr_numbers'                // Reconnaissance de chiffres
  | 'ocr_date'                   // Reconnaissance de date
  | 'ocr_lot'                    // Numéro de lot
  | 'ocr_serial'                 // Numéro de série
  | 'ocv_verify'                 // Vérification de caractères (OCV)
  | 'ocr_dot_matrix'             // Matrice de points
  | 'ocr_engraving'              // Gravure laser/mécanique
  | 'ocr_mold_number'            // Numéro de moule
  | 'ocr_mold_pearl'             // Numéro de moule par perles

  // === CODES ===
  | 'barcode_1d'                 // Code-barres 1D (EAN, UPC, Code128...)
  | 'barcode_2d_qr'              // QR Code
  | 'barcode_2d_datamatrix'      // DataMatrix
  | 'barcode_2d_pdf417'          // PDF417
  | 'barcode_dpm'                // Direct Part Marking

  // === ANALYSE BLOB ===
  | 'blob_count'                 // Comptage de blobs
  | 'blob_area'                  // Surface des blobs
  | 'blob_position'              // Position des blobs
  | 'blob_orientation'           // Orientation des blobs
  | 'blob_shape_features'        // Caractéristiques de forme
  | 'blob_color_filter'          // Filtrage par couleur

  // === DÉTECTION DE CONTOURS ===
  | 'edge_canny'                 // Canny edge detection
  | 'edge_sobel'                 // Sobel
  | 'edge_laplacian'             // Laplacien
  | 'edge_subpixel'              // Précision subpixel
  | 'edge_line_fit'              // Ajustement de ligne
  | 'edge_circle_fit'            // Ajustement de cercle
  | 'edge_ellipse_fit'           // Ajustement d'ellipse
  | 'edge_contour_trace'         // Suivi de contour

  // === ANALYSE COULEUR ===
  | 'color_histogram'            // Histogramme couleur
  | 'color_match'                // Correspondance couleur
  | 'color_classification'       // Classification par couleur
  | 'color_segmentation'         // Segmentation couleur
  | 'color_uniformity'           // Uniformité couleur
  | 'color_difference'           // Différence de couleur (Delta E)

  // === ANALYSE DE FORME ===
  | 'shape_circle'               // Détection de cercle
  | 'shape_rectangle'            // Détection de rectangle
  | 'shape_polygon'              // Détection de polygone
  | 'shape_ellipse'              // Détection d'ellipse
  | 'shape_line'                 // Détection de ligne
  | 'shape_arbitrary'            // Forme arbitraire

  // === DÉTECTION DE DÉFAUTS ===
  | 'defect_scratch'             // Rayures
  | 'defect_crack'               // Fissures
  | 'defect_stain'               // Taches
  | 'defect_bubble'              // Bulles
  | 'defect_dent'                // Bosses/creux
  | 'defect_contamination'       // Contamination
  | 'defect_surface'             // Défaut de surface (général)
  | 'defect_golden_sample'       // Comparaison au golden sample
  | 'defect_texture'             // Analyse de texture

  // === IDENTIFICATION ===
  | 'id_logo'                    // Reconnaissance de logo
  | 'id_emblem'                  // Reconnaissance de blason
  | 'id_label'                   // Reconnaissance d'étiquette
  | 'id_brand'                   // Reconnaissance de marque
  | 'id_model'                   // Identification de modèle
  | 'id_product'                 // Identification produit
  | 'id_packaging'               // Identification emballage

  // === CALIBRATION ===
  | 'calib_pixel_to_mm'          // Conversion pixel -> mm
  | 'calib_perspective'          // Correction perspective
  | 'calib_lens_distortion'      // Correction distorsion
  | 'calib_checkerboard';        // Calibration damier

// Paramètres de pré-traitement d'image
export interface PreprocessingParams {
  // Conversion couleur
  colorSpace: 'rgb' | 'grayscale' | 'hsv' | 'lab' | 'ycrcb';
  // Filtrage
  blur?: { type: 'gaussian' | 'median' | 'bilateral'; kernelSize: number };
  sharpen?: { strength: number };
  denoise?: { strength: number };
  // Ajustements
  brightness?: number;
  contrast?: number;
  gamma?: number;
  // Morphologie
  morphology?: {
    operation: 'erode' | 'dilate' | 'open' | 'close' | 'gradient' | 'tophat' | 'blackhat';
    kernelSize: number;
    kernelShape: 'rect' | 'ellipse' | 'cross';
    iterations: number;
  };
  // Seuillage
  threshold?: {
    type: 'binary' | 'otsu' | 'adaptive' | 'triangle';
    value?: number;
    blockSize?: number;
    c?: number;
  };
  // Transformation géométrique
  rotation?: number;
  scale?: number;
}

// Interface de base pour tous les paramètres d'algorithme
export interface BaseAlgorithmParams {
  enabled: boolean;
  name: string;
  description?: string;
  // Seuils de tolérance
  tolerance?: {
    nominal: number;
    min: number;
    max: number;
    unit: string;
  };
  // Région d'intérêt relative à la zone
  roi?: {
    offsetX: number;
    offsetY: number;
    width: number;
    height: number;
  };
  // Pré-traitement
  preprocessing?: PreprocessingParams;
  // Résultat attendu
  expectedResult?: unknown;
}

// ============================================================================
// PARAMÈTRES SPÉCIFIQUES PAR TYPE D'ALGORITHME
// ============================================================================

// === MESURES ===
export interface MeasureDistanceParams extends BaseAlgorithmParams {
  type: 'measure_distance';
  edgeDetection: 'canny' | 'sobel' | 'gradient';
  edgePolarity: 'dark_to_light' | 'light_to_dark' | 'any';
  subpixelPrecision: boolean;
  measureMode: 'edge_to_edge' | 'center_to_center' | 'edge_to_center';
  referencePoint1?: { x: number; y: number };
  referencePoint2?: { x: number; y: number };
}

export interface MeasureDiameterParams extends BaseAlgorithmParams {
  type: 'measure_diameter';
  fitMethod: 'least_squares' | 'ransac' | 'hough';
  minRadius: number;
  maxRadius: number;
  edgeStrength: number;
  circularityThreshold: number;
}

export interface MeasureAngleParams extends BaseAlgorithmParams {
  type: 'measure_angle';
  lineDetection: 'hough' | 'ransac' | 'edge_fit';
  minLineLength: number;
  angleUnit: 'degrees' | 'radians';
}

export interface MeasureAreaParams extends BaseAlgorithmParams {
  type: 'measure_area';
  segmentationMethod: 'threshold' | 'watershed' | 'grabcut' | 'contour';
  includeHoles: boolean;
  minArea: number;
  maxArea: number;
}

// === PRÉSENCE ===
export interface PresenceParams extends BaseAlgorithmParams {
  type: 'presence_object' | 'presence_feature' | 'presence_label' | 'presence_cap' | 'presence_seal' | 'presence_print' | 'presence_marking';
  detectionMethod: 'template' | 'blob' | 'edge' | 'histogram';
  minMatchScore: number;
  expectedState: 'present' | 'absent';
  referenceImage?: string; // Base64 encoded
  colorFilter?: { hMin: number; hMax: number; sMin: number; sMax: number; vMin: number; vMax: number };
}

// === PATTERN MATCHING ===
export interface PatternMatchParams extends BaseAlgorithmParams {
  type: 'pattern_template' | 'pattern_shape' | 'pattern_ncc' | 'pattern_geometric' | 'pattern_deformable' | 'pattern_multi_scale' | 'pattern_rotation_invariant';
  templateImage: string; // Base64 encoded
  minScore: number;
  maxOccurrences: number;
  rotationRange: { min: number; max: number };
  scaleRange: { min: number; max: number };
  pyramidLevels: number;
  subpixelPrecision: boolean;
  greediness: number; // 0-1, vitesse vs précision
}

// === OCR ===
export interface OCRParams extends BaseAlgorithmParams {
  type: 'ocr_text' | 'ocr_numbers' | 'ocr_date' | 'ocr_lot' | 'ocr_serial' | 'ocv_verify' | 'ocr_dot_matrix' | 'ocr_engraving' | 'ocr_mold_number' | 'ocr_mold_pearl';
  fontType: 'standard' | 'dot_matrix' | 'ocr_a' | 'ocr_b' | 'industrial' | 'handwritten' | 'engraved' | 'embossed';
  characterSet: string; // Ex: "0123456789ABCDEF"
  minCharHeight: number;
  maxCharHeight: number;
  textPolarity: 'dark_on_light' | 'light_on_dark' | 'auto';
  expectedFormat?: string; // Regex ou format attendu
  verifyAgainst?: string; // Texte de référence pour OCV
  language?: 'fra' | 'eng' | 'deu' | 'multi';
  // Spécifique aux perles (numéro de moule)
  pearlCount?: number;
  pearlArrangement?: 'linear' | 'circular' | 'grid';
}

// === CODES-BARRES ===
export interface BarcodeParams extends BaseAlgorithmParams {
  type: 'barcode_1d' | 'barcode_2d_qr' | 'barcode_2d_datamatrix' | 'barcode_2d_pdf417' | 'barcode_dpm';
  symbologies: string[]; // Ex: ['ean13', 'code128', 'qr']
  verifyChecksum: boolean;
  expectedContent?: string;
  contentFormat?: string; // Regex
  minModuleSize?: number;
  maxModuleSize?: number;
  polarity: 'dark_on_light' | 'light_on_dark' | 'auto';
  // DPM spécifique
  dpmMode?: 'dot_peen' | 'laser' | 'inkjet' | 'chemical_etch';
}


// === BLOB ANALYSIS ===
export interface BlobParams extends BaseAlgorithmParams {
  type: 'blob_count' | 'blob_area' | 'blob_position' | 'blob_orientation' | 'blob_shape_features' | 'blob_color_filter';
  binarization: 'threshold' | 'adaptive' | 'color_filter' | 'gradient';
  thresholdValue?: number;
  colorRange?: { hMin: number; hMax: number; sMin: number; sMax: number; vMin: number; vMax: number };
  minArea: number;
  maxArea: number;
  connectivity: 4 | 8;
  fillHoles: boolean;
  sortBy: 'area' | 'x' | 'y' | 'perimeter';
  expectedCount?: { min: number; max: number };
}

// === EDGE DETECTION ===
export interface EdgeParams extends BaseAlgorithmParams {
  type: 'edge_canny' | 'edge_sobel' | 'edge_laplacian' | 'edge_subpixel' | 'edge_line_fit' | 'edge_circle_fit' | 'edge_ellipse_fit' | 'edge_contour_trace';
  threshold1: number;
  threshold2: number;
  apertureSize: 3 | 5 | 7;
  polarity: 'positive' | 'negative' | 'both';
  // Pour ajustement géométrique
  fitMethod?: 'least_squares' | 'ransac' | 'huber';
  minPoints?: number;
  maxOutlierRatio?: number;
}

// === COLOR ANALYSIS ===
export interface ColorParams extends BaseAlgorithmParams {
  type: 'color_histogram' | 'color_match' | 'color_classification' | 'color_segmentation' | 'color_uniformity' | 'color_difference';
  colorSpace: 'rgb' | 'hsv' | 'lab' | 'xyz';
  referenceColor?: { r: number; g: number; b: number } | { h: number; s: number; v: number } | { l: number; a: number; b: number };
  deltaEThreshold?: number; // Pour color_difference
  uniformityThreshold?: number;
  classLabels?: string[]; // Pour classification
  classColors?: Array<{ label: string; color: { r: number; g: number; b: number }; tolerance: number }>;
}

// === SHAPE DETECTION ===
export interface ShapeParams extends BaseAlgorithmParams {
  type: 'shape_circle' | 'shape_rectangle' | 'shape_polygon' | 'shape_ellipse' | 'shape_line' | 'shape_arbitrary';
  detectionMethod: 'hough' | 'contour' | 'ransac';
  minSize: number;
  maxSize: number;
  // Spécifique selon la forme
  polygonSides?: number;
  circularityMin?: number;
  aspectRatioRange?: { min: number; max: number };
  // Pour forme arbitraire
  shapeModel?: string; // Base64 encoded contour model
}

// === DEFECT DETECTION ===
export interface DefectParams extends BaseAlgorithmParams {
  type: 'defect_scratch' | 'defect_crack' | 'defect_stain' | 'defect_bubble' | 'defect_dent' | 'defect_contamination' | 'defect_surface' | 'defect_golden_sample' | 'defect_texture';
  sensitivity: number; // 0-100
  minDefectSize: number;
  maxDefectSize?: number;
  goldenSampleImage?: string; // Base64 pour comparaison
  textureModel?: string; // Modèle de texture appris
  defectTypes?: string[]; // Types de défauts à détecter
  // Analyse de texture
  textureFeatures?: ('contrast' | 'homogeneity' | 'energy' | 'correlation')[];
  gaborFilters?: { frequency: number; orientation: number }[];
}

// === IDENTIFICATION ===
export interface IdentificationParams extends BaseAlgorithmParams {
  type: 'id_logo' | 'id_emblem' | 'id_label' | 'id_brand' | 'id_model' | 'id_product' | 'id_packaging';
  referenceImages: Array<{ id: string; name: string; image: string; metadata?: Record<string, unknown> }>;
  minMatchScore: number;
  allowRotation: boolean;
  allowScale: boolean;
  rotationRange?: { min: number; max: number };
  scaleRange?: { min: number; max: number };
  // Pour labels/étiquettes
  labelLayout?: {
    fields: Array<{
      name: string;
      type: 'text' | 'barcode' | 'logo' | 'image';
      position: { x: number; y: number; width: number; height: number };
      validation?: string;
    }>;
  };
}

// === CALIBRATION ===
export interface CalibrationParams extends BaseAlgorithmParams {
  type: 'calib_pixel_to_mm' | 'calib_perspective' | 'calib_lens_distortion' | 'calib_checkerboard';
  pixelToMmRatio?: number;
  distortionCoefficients?: number[];
  cameraMatrix?: number[][];
  perspectiveMatrix?: number[][];
  checkerboardSize?: { rows: number; cols: number; squareSize: number };
}

// Union type de tous les paramètres d'algorithme
export type AlgorithmParams =
  | MeasureDistanceParams
  | MeasureDiameterParams
  | MeasureAngleParams
  | MeasureAreaParams
  | PresenceParams
  | PatternMatchParams
  | OCRParams
  | BarcodeParams
  | BlobParams
  | EdgeParams
  | ColorParams
  | ShapeParams
  | DefectParams
  | IdentificationParams
  | CalibrationParams;

// ============================================================================
// ZONES ET CONFIGURATION
// ============================================================================

// Type de zone
export type ZoneType =
  | 'static'           // Zone statique (rectangle, cercle, polygone)
  | 'dynamic_contour'  // Suit le contour d'un objet
  | 'dynamic_template' // Suit une template
  | 'dynamic_edge'     // Suit un bord
  | 'relative';        // Relative à une autre zone

// Forme de zone
export type ZoneShape = 'rectangle' | 'circle' | 'ellipse' | 'polygon' | 'freeform' | 'ring' | 'annulus';

// Configuration d'une zone d'inspection
export interface InspectionZone {
  id: string;
  name: string;
  description?: string;
  enabled: boolean;

  // Géométrie
  shape: ZoneShape;
  geometry: ZoneGeometry;

  // Type de zone
  zoneType: ZoneType;
  dynamicConfig?: DynamicZoneConfig;

  // Relations avec d'autres zones
  parentZoneId?: string;         // Zone parente (pour zones relatives)
  excludeZoneIds?: string[];     // Zones à exclure (intersection)

  // Algorithmes associés (un ou plusieurs)
  algorithms: ZoneAlgorithm[];

  // Ordre d'exécution
  executionOrder: number;

  // Affichage
  color: string;
  opacity: number;
  showLabel: boolean;
  layer: number;
}

// Géométrie de zone
export interface ZoneGeometry {
  // Rectangle
  x?: number;
  y?: number;
  width?: number;
  height?: number;
  rotation?: number;

  // Cercle / Ellipse
  centerX?: number;
  centerY?: number;
  radius?: number;
  radiusX?: number;
  radiusY?: number;

  // Anneau (ring)
  innerRadius?: number;
  outerRadius?: number;

  // Polygone / Freeform
  points?: Array<{ x: number; y: number }>;
}

// Configuration de zone dynamique
export interface DynamicZoneConfig {
  // Pour dynamic_contour
  contourDetection?: {
    method: 'canny' | 'threshold' | 'color';
    offset: number; // Décalage par rapport au contour
    smoothing: number;
  };

  // Pour dynamic_template
  templateConfig?: {
    templateImage: string;
    minScore: number;
    searchRegion: { x: number; y: number; width: number; height: number };
  };

  // Pour dynamic_edge
  edgeConfig?: {
    referenceEdge: 'top' | 'bottom' | 'left' | 'right' | 'custom';
    offset: number;
    width: number;
  };

  // Pour relative
  relativeConfig?: {
    referenceZoneId: string;
    anchor: 'center' | 'top' | 'bottom' | 'left' | 'right' | 'top-left' | 'top-right' | 'bottom-left' | 'bottom-right';
    offsetX: number;
    offsetY: number;
  };
}

// Algorithme associé à une zone
export interface ZoneAlgorithm {
  id: string;
  algorithmType: AlgorithmType;
  params: AlgorithmParams;
  enabled: boolean;
  executionOrder: number;
  // Résultat stocké
  lastResult?: AlgorithmResult;
}

// Résultat d'exécution d'un algorithme
export interface AlgorithmResult {
  success: boolean;
  passed: boolean;
  timestamp: Date;
  executionTimeMs: number;

  // Valeurs mesurées
  measurements?: Record<string, number | string>;

  // Coordonnées trouvées
  positions?: Array<{ x: number; y: number; score?: number }>;

  // Texte reconnu (OCR)
  text?: string;
  confidence?: number;

  // Code-barres
  barcodeData?: string;
  barcodeType?: string;

  // Défauts
  defects?: Array<{
    type: string;
    x: number;
    y: number;
    width: number;
    height: number;
    severity: 'low' | 'medium' | 'high' | 'critical';
  }>;

  // Image annotée (Base64)
  annotatedImage?: string;

  // Message d'erreur
  errorMessage?: string;
}



// ============================================================================
// CATALOGUE DES ALGORITHMES
// ============================================================================

export interface AlgorithmDefinition {
  type: AlgorithmType;
  category: AlgorithmCategory;
  name: string;
  description: string;
  icon: string; // Lucide icon name
  defaultParams: Partial<AlgorithmParams>;
}

export const ALGORITHM_CATALOG: AlgorithmDefinition[] = [
  // === MESURES ===
  { type: 'measure_distance', category: 'measurement', name: 'Distance', description: 'Mesure la distance entre deux points ou bords', icon: 'Ruler', defaultParams: { type: 'measure_distance', enabled: true, name: 'Mesure distance', edgeDetection: 'canny', edgePolarity: 'any', subpixelPrecision: true, measureMode: 'edge_to_edge' } },
  { type: 'measure_diameter', category: 'measurement', name: 'Diamètre', description: 'Mesure le diamètre d\'un cercle détecté', icon: 'Circle', defaultParams: { type: 'measure_diameter', enabled: true, name: 'Mesure diamètre', fitMethod: 'least_squares', minRadius: 10, maxRadius: 500, edgeStrength: 30, circularityThreshold: 0.8 } },
  { type: 'measure_radius', category: 'measurement', name: 'Rayon', description: 'Mesure le rayon d\'un arc ou cercle', icon: 'CircleDot', defaultParams: { enabled: true, name: 'Mesure rayon' } },
  { type: 'measure_angle', category: 'measurement', name: 'Angle', description: 'Mesure l\'angle entre deux lignes', icon: 'CornerUpRight', defaultParams: { type: 'measure_angle', enabled: true, name: 'Mesure angle', lineDetection: 'hough', minLineLength: 20, angleUnit: 'degrees' } },
  { type: 'measure_width', category: 'measurement', name: 'Largeur', description: 'Mesure la largeur d\'un objet', icon: 'ArrowLeftRight', defaultParams: { enabled: true, name: 'Mesure largeur' } },
  { type: 'measure_height', category: 'measurement', name: 'Hauteur', description: 'Mesure la hauteur d\'un objet', icon: 'ArrowUpDown', defaultParams: { enabled: true, name: 'Mesure hauteur' } },
  { type: 'measure_area', category: 'measurement', name: 'Surface', description: 'Calcule la surface d\'une région', icon: 'Square', defaultParams: { type: 'measure_area', enabled: true, name: 'Mesure surface', segmentationMethod: 'threshold', includeHoles: false, minArea: 100, maxArea: 1000000 } },
  { type: 'measure_perimeter', category: 'measurement', name: 'Périmètre', description: 'Mesure le périmètre d\'un contour', icon: 'SquareDashed', defaultParams: { enabled: true, name: 'Mesure périmètre' } },
  { type: 'measure_roundness', category: 'measurement', name: 'Circularité', description: 'Évalue la circularité d\'une forme (0-1)', icon: 'Circle', defaultParams: { enabled: true, name: 'Mesure circularité' } },
  { type: 'measure_rectangularity', category: 'measurement', name: 'Rectangularité', description: 'Évalue la rectangularité d\'une forme (0-1)', icon: 'RectangleHorizontal', defaultParams: { enabled: true, name: 'Mesure rectangularité' } },
  { type: 'measure_position', category: 'measurement', name: 'Position', description: 'Détermine la position X, Y d\'un objet', icon: 'Crosshair', defaultParams: { enabled: true, name: 'Mesure position' } },
  { type: 'measure_gap', category: 'measurement', name: 'Écart / Gap', description: 'Mesure l\'écart entre deux éléments', icon: 'Space', defaultParams: { enabled: true, name: 'Mesure écart' } },
  { type: 'measure_concentricity', category: 'measurement', name: 'Concentricité', description: 'Vérifie la concentricité de cercles', icon: 'Target', defaultParams: { enabled: true, name: 'Mesure concentricité' } },
  { type: 'measure_parallelism', category: 'measurement', name: 'Parallélisme', description: 'Vérifie le parallélisme de lignes', icon: 'AlignVerticalSpaceAround', defaultParams: { enabled: true, name: 'Mesure parallélisme' } },
  { type: 'measure_perpendicularity', category: 'measurement', name: 'Perpendicularité', description: 'Vérifie la perpendicularité de lignes', icon: 'CornerDownRight', defaultParams: { enabled: true, name: 'Mesure perpendicularité' } },
  { type: 'measure_symmetry', category: 'measurement', name: 'Symétrie', description: 'Évalue la symétrie d\'un objet', icon: 'Columns', defaultParams: { enabled: true, name: 'Mesure symétrie' } },
  { type: 'measure_ovality', category: 'measurement', name: 'Ovalité', description: 'Mesure l\'ovalité d\'une forme', icon: 'Oval', defaultParams: { enabled: true, name: 'Mesure ovalité' } },
  { type: 'measure_thickness', category: 'measurement', name: 'Épaisseur', description: 'Mesure l\'épaisseur d\'une paroi', icon: 'Layers', defaultParams: { enabled: true, name: 'Mesure épaisseur' } },

  // === PRÉSENCE / ABSENCE ===
  { type: 'presence_object', category: 'presence', name: 'Objet', description: 'Détecte la présence ou absence d\'un objet', icon: 'Box', defaultParams: { type: 'presence_object', enabled: true, name: 'Présence objet', detectionMethod: 'template', minMatchScore: 0.7, expectedState: 'present' } },
  { type: 'presence_feature', category: 'presence', name: 'Caractéristique', description: 'Vérifie une caractéristique spécifique', icon: 'Sparkles', defaultParams: { type: 'presence_feature', enabled: true, name: 'Présence caractéristique', detectionMethod: 'blob', minMatchScore: 0.7, expectedState: 'present' } },
  { type: 'presence_label', category: 'presence', name: 'Étiquette', description: 'Vérifie la présence d\'une étiquette', icon: 'Tag', defaultParams: { type: 'presence_label', enabled: true, name: 'Présence étiquette', detectionMethod: 'template', minMatchScore: 0.75, expectedState: 'present' } },
  { type: 'presence_cap', category: 'presence', name: 'Bouchon', description: 'Vérifie la présence du bouchon', icon: 'CircleDot', defaultParams: { type: 'presence_cap', enabled: true, name: 'Présence bouchon', detectionMethod: 'edge', minMatchScore: 0.8, expectedState: 'present' } },
  { type: 'presence_seal', category: 'presence', name: 'Opercule / Joint', description: 'Vérifie la présence d\'un opercule ou joint', icon: 'Shield', defaultParams: { type: 'presence_seal', enabled: true, name: 'Présence opercule', detectionMethod: 'histogram', minMatchScore: 0.7, expectedState: 'present' } },
  { type: 'presence_print', category: 'presence', name: 'Impression', description: 'Vérifie la présence d\'une impression', icon: 'Printer', defaultParams: { type: 'presence_print', enabled: true, name: 'Présence impression', detectionMethod: 'template', minMatchScore: 0.65, expectedState: 'present' } },
  { type: 'presence_marking', category: 'presence', name: 'Marquage', description: 'Vérifie la présence d\'un marquage', icon: 'PenTool', defaultParams: { type: 'presence_marking', enabled: true, name: 'Présence marquage', detectionMethod: 'edge', minMatchScore: 0.6, expectedState: 'present' } },

  // === PATTERN MATCHING ===
  { type: 'pattern_template', category: 'pattern', name: 'Template Matching', description: 'Correspondance par modèle (NCC)', icon: 'Image', defaultParams: { type: 'pattern_template', enabled: true, name: 'Template matching', templateImage: '', minScore: 0.8, maxOccurrences: 1, rotationRange: { min: -5, max: 5 }, scaleRange: { min: 0.95, max: 1.05 }, pyramidLevels: 4, subpixelPrecision: true, greediness: 0.9 } },
  { type: 'pattern_shape', category: 'pattern', name: 'Shape-Based Matching', description: 'Correspondance basée sur les contours (type HALCON)', icon: 'Shapes', defaultParams: { type: 'pattern_shape', enabled: true, name: 'Shape matching', templateImage: '', minScore: 0.7, maxOccurrences: 1, rotationRange: { min: -180, max: 180 }, scaleRange: { min: 0.8, max: 1.2 }, pyramidLevels: 5, subpixelPrecision: true, greediness: 0.8 } },
  { type: 'pattern_ncc', category: 'pattern', name: 'NCC', description: 'Normalized Cross Correlation', icon: 'Grid3x3', defaultParams: { type: 'pattern_ncc', enabled: true, name: 'NCC matching', templateImage: '', minScore: 0.85, maxOccurrences: 1, rotationRange: { min: 0, max: 0 }, scaleRange: { min: 1, max: 1 }, pyramidLevels: 3, subpixelPrecision: false, greediness: 0.95 } },
  { type: 'pattern_geometric', category: 'pattern', name: 'Géométrique', description: 'Correspondance par primitives géométriques', icon: 'Pentagon', defaultParams: { type: 'pattern_geometric', enabled: true, name: 'Geometric matching', templateImage: '', minScore: 0.75, maxOccurrences: 1, rotationRange: { min: -180, max: 180 }, scaleRange: { min: 0.9, max: 1.1 }, pyramidLevels: 4, subpixelPrecision: true, greediness: 0.85 } },
  { type: 'pattern_deformable', category: 'pattern', name: 'Déformable', description: 'Matching avec déformation locale', icon: 'Move3d', defaultParams: { type: 'pattern_deformable', enabled: true, name: 'Deformable matching', templateImage: '', minScore: 0.65, maxOccurrences: 1, rotationRange: { min: -30, max: 30 }, scaleRange: { min: 0.85, max: 1.15 }, pyramidLevels: 4, subpixelPrecision: true, greediness: 0.7 } },
  { type: 'pattern_multi_scale', category: 'pattern', name: 'Multi-échelle', description: 'Recherche à plusieurs échelles', icon: 'Maximize2', defaultParams: { type: 'pattern_multi_scale', enabled: true, name: 'Multi-scale matching', templateImage: '', minScore: 0.75, maxOccurrences: 5, rotationRange: { min: -180, max: 180 }, scaleRange: { min: 0.5, max: 2.0 }, pyramidLevels: 6, subpixelPrecision: true, greediness: 0.8 } },
  { type: 'pattern_rotation_invariant', category: 'pattern', name: 'Invariant rotation', description: 'Insensible à la rotation', icon: 'RotateCw', defaultParams: { type: 'pattern_rotation_invariant', enabled: true, name: 'Rotation invariant matching', templateImage: '', minScore: 0.7, maxOccurrences: 1, rotationRange: { min: -180, max: 180 }, scaleRange: { min: 0.95, max: 1.05 }, pyramidLevels: 4, subpixelPrecision: true, greediness: 0.85 } },

  // === OCR / OCV ===
  { type: 'ocr_text', category: 'ocr', name: 'Texte', description: 'Reconnaissance de texte général', icon: 'Type', defaultParams: { type: 'ocr_text', enabled: true, name: 'OCR texte', fontType: 'standard', characterSet: 'ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789', minCharHeight: 10, maxCharHeight: 100, textPolarity: 'auto', language: 'fra' } },
  { type: 'ocr_numbers', category: 'ocr', name: 'Chiffres', description: 'Reconnaissance de chiffres uniquement', icon: 'Hash', defaultParams: { type: 'ocr_numbers', enabled: true, name: 'OCR chiffres', fontType: 'standard', characterSet: '0123456789', minCharHeight: 10, maxCharHeight: 100, textPolarity: 'auto' } },
  { type: 'ocr_date', category: 'ocr', name: 'Date', description: 'Reconnaissance et validation de date', icon: 'Calendar', defaultParams: { type: 'ocr_date', enabled: true, name: 'OCR date', fontType: 'standard', characterSet: '0123456789/-.', minCharHeight: 8, maxCharHeight: 50, textPolarity: 'auto', expectedFormat: 'DD/MM/YYYY' } },
  { type: 'ocr_lot', category: 'ocr', name: 'N° de lot', description: 'Lecture du numéro de lot', icon: 'PackageSearch', defaultParams: { type: 'ocr_lot', enabled: true, name: 'OCR n° lot', fontType: 'industrial', characterSet: 'ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-', minCharHeight: 8, maxCharHeight: 40, textPolarity: 'auto' } },
  { type: 'ocr_serial', category: 'ocr', name: 'N° de série', description: 'Lecture du numéro de série', icon: 'Barcode', defaultParams: { type: 'ocr_serial', enabled: true, name: 'OCR n° série', fontType: 'industrial', characterSet: 'ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789', minCharHeight: 8, maxCharHeight: 40, textPolarity: 'auto' } },
  { type: 'ocv_verify', category: 'ocr', name: 'OCV Vérification', description: 'Vérification de caractères par rapport à un modèle', icon: 'CheckSquare', defaultParams: { type: 'ocv_verify', enabled: true, name: 'OCV vérification', fontType: 'standard', characterSet: '', minCharHeight: 8, maxCharHeight: 50, textPolarity: 'auto', verifyAgainst: '' } },
  { type: 'ocr_dot_matrix', category: 'ocr', name: 'Matrice de points', description: 'Lecture d\'impression matricielle', icon: 'Grid2x2', defaultParams: { type: 'ocr_dot_matrix', enabled: true, name: 'OCR matriciel', fontType: 'dot_matrix', characterSet: 'ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789', minCharHeight: 10, maxCharHeight: 60, textPolarity: 'dark_on_light' } },
  { type: 'ocr_engraving', category: 'ocr', name: 'Gravure', description: 'Lecture de gravure laser ou mécanique', icon: 'PenTool', defaultParams: { type: 'ocr_engraving', enabled: true, name: 'OCR gravure', fontType: 'engraved', characterSet: 'ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789', minCharHeight: 5, maxCharHeight: 30, textPolarity: 'auto' } },
  { type: 'ocr_mold_number', category: 'ocr', name: 'N° de moule', description: 'Lecture du numéro de moule gravé', icon: 'Factory', defaultParams: { type: 'ocr_mold_number', enabled: true, name: 'N° moule', fontType: 'embossed', characterSet: '0123456789ABCDEF', minCharHeight: 3, maxCharHeight: 20, textPolarity: 'auto' } },
  { type: 'ocr_mold_pearl', category: 'ocr', name: 'N° moule par perles', description: 'Lecture du numéro de moule par comptage de perles', icon: 'CircleDashed', defaultParams: { type: 'ocr_mold_pearl', enabled: true, name: 'N° moule perles', fontType: 'embossed', characterSet: '0123456789', minCharHeight: 2, maxCharHeight: 10, textPolarity: 'auto', pearlCount: 12, pearlArrangement: 'circular' } },

  // === CODES-BARRES ===
  { type: 'barcode_1d', category: 'barcode', name: 'Code-barres 1D', description: 'Lecture de codes-barres linéaires', icon: 'Barcode', defaultParams: { type: 'barcode_1d', enabled: true, name: 'Code-barres 1D', symbologies: ['ean13', 'code128', 'code39'], verifyChecksum: true, polarity: 'auto' } },
  { type: 'barcode_2d_qr', category: 'barcode', name: 'QR Code', description: 'Lecture de QR Codes', icon: 'QrCode', defaultParams: { type: 'barcode_2d_qr', enabled: true, name: 'QR Code', symbologies: ['qr'], verifyChecksum: true, polarity: 'auto' } },
  { type: 'barcode_2d_datamatrix', category: 'barcode', name: 'DataMatrix', description: 'Lecture de codes DataMatrix', icon: 'Grid3x3', defaultParams: { type: 'barcode_2d_datamatrix', enabled: true, name: 'DataMatrix', symbologies: ['datamatrix'], verifyChecksum: true, polarity: 'auto' } },
  { type: 'barcode_2d_pdf417', category: 'barcode', name: 'PDF417', description: 'Lecture de codes PDF417', icon: 'StretchHorizontal', defaultParams: { type: 'barcode_2d_pdf417', enabled: true, name: 'PDF417', symbologies: ['pdf417'], verifyChecksum: true, polarity: 'auto' } },
  { type: 'barcode_dpm', category: 'barcode', name: 'DPM', description: 'Direct Part Marking (gravure, micropercussion)', icon: 'Stamp', defaultParams: { type: 'barcode_dpm', enabled: true, name: 'DPM', symbologies: ['datamatrix'], verifyChecksum: true, polarity: 'auto', dpmMode: 'laser' } },

  // === ANALYSE BLOB ===
  { type: 'blob_count', category: 'blob', name: 'Comptage', description: 'Compte le nombre de blobs', icon: 'Boxes', defaultParams: { type: 'blob_count', enabled: true, name: 'Comptage blobs', binarization: 'threshold', minArea: 50, maxArea: 100000, connectivity: 8, fillHoles: true, sortBy: 'area' } },
  { type: 'blob_area', category: 'blob', name: 'Surface blobs', description: 'Mesure la surface des blobs', icon: 'Square', defaultParams: { type: 'blob_area', enabled: true, name: 'Surface blobs', binarization: 'threshold', minArea: 50, maxArea: 100000, connectivity: 8, fillHoles: true, sortBy: 'area' } },
  { type: 'blob_position', category: 'blob', name: 'Position blobs', description: 'Détermine la position des blobs', icon: 'MapPin', defaultParams: { type: 'blob_position', enabled: true, name: 'Position blobs', binarization: 'threshold', minArea: 50, maxArea: 100000, connectivity: 8, fillHoles: true, sortBy: 'y' } },
  { type: 'blob_orientation', category: 'blob', name: 'Orientation', description: 'Mesure l\'orientation des blobs', icon: 'RotateCw', defaultParams: { type: 'blob_orientation', enabled: true, name: 'Orientation blobs', binarization: 'threshold', minArea: 100, maxArea: 100000, connectivity: 8, fillHoles: true, sortBy: 'area' } },
  { type: 'blob_shape_features', category: 'blob', name: 'Caractéristiques', description: 'Extrait les caractéristiques de forme', icon: 'Shapes', defaultParams: { type: 'blob_shape_features', enabled: true, name: 'Features blobs', binarization: 'threshold', minArea: 100, maxArea: 100000, connectivity: 8, fillHoles: true, sortBy: 'area' } },
  { type: 'blob_color_filter', category: 'blob', name: 'Filtre couleur', description: 'Détecte les blobs par couleur', icon: 'Palette', defaultParams: { type: 'blob_color_filter', enabled: true, name: 'Blobs par couleur', binarization: 'color_filter', colorRange: { hMin: 0, hMax: 180, sMin: 50, sMax: 255, vMin: 50, vMax: 255 }, minArea: 50, maxArea: 100000, connectivity: 8, fillHoles: true, sortBy: 'area' } },

  // === DÉTECTION DE CONTOURS ===
  { type: 'edge_canny', category: 'edge', name: 'Canny', description: 'Détection de contours Canny', icon: 'SquareAsterisk', defaultParams: { type: 'edge_canny', enabled: true, name: 'Canny edges', threshold1: 50, threshold2: 150, apertureSize: 3, polarity: 'both' } },
  { type: 'edge_sobel', category: 'edge', name: 'Sobel', description: 'Détection de contours Sobel', icon: 'SquareDashed', defaultParams: { type: 'edge_sobel', enabled: true, name: 'Sobel edges', threshold1: 50, threshold2: 150, apertureSize: 3, polarity: 'both' } },
  { type: 'edge_subpixel', category: 'edge', name: 'Subpixel', description: 'Contours avec précision subpixel', icon: 'Microscope', defaultParams: { type: 'edge_subpixel', enabled: true, name: 'Subpixel edges', threshold1: 30, threshold2: 100, apertureSize: 5, polarity: 'both' } },
  { type: 'edge_line_fit', category: 'edge', name: 'Ajustement ligne', description: 'Détecte et ajuste des lignes', icon: 'Minus', defaultParams: { type: 'edge_line_fit', enabled: true, name: 'Line fit', threshold1: 50, threshold2: 150, apertureSize: 3, polarity: 'both', fitMethod: 'ransac', minPoints: 10 } },
  { type: 'edge_circle_fit', category: 'edge', name: 'Ajustement cercle', description: 'Détecte et ajuste des cercles', icon: 'Circle', defaultParams: { type: 'edge_circle_fit', enabled: true, name: 'Circle fit', threshold1: 50, threshold2: 150, apertureSize: 3, polarity: 'both', fitMethod: 'least_squares', minPoints: 20 } },
  { type: 'edge_ellipse_fit', category: 'edge', name: 'Ajustement ellipse', description: 'Détecte et ajuste des ellipses', icon: 'Ellipsis', defaultParams: { type: 'edge_ellipse_fit', enabled: true, name: 'Ellipse fit', threshold1: 50, threshold2: 150, apertureSize: 3, polarity: 'both', fitMethod: 'least_squares', minPoints: 30 } },
  { type: 'edge_contour_trace', category: 'edge', name: 'Suivi contour', description: 'Trace les contours fermés', icon: 'Route', defaultParams: { type: 'edge_contour_trace', enabled: true, name: 'Contour trace', threshold1: 50, threshold2: 150, apertureSize: 3, polarity: 'both' } },

  // === ANALYSE COULEUR ===
  { type: 'color_histogram', category: 'color', name: 'Histogramme', description: 'Analyse l\'histogramme couleur', icon: 'BarChart3', defaultParams: { type: 'color_histogram', enabled: true, name: 'Histogramme couleur', colorSpace: 'hsv' } },
  { type: 'color_match', category: 'color', name: 'Correspondance', description: 'Vérifie la correspondance couleur', icon: 'Pipette', defaultParams: { type: 'color_match', enabled: true, name: 'Color match', colorSpace: 'lab', referenceColor: { l: 50, a: 0, b: 0 }, deltaEThreshold: 5 } },
  { type: 'color_classification', category: 'color', name: 'Classification', description: 'Classe les pixels par couleur', icon: 'Grid2x2', defaultParams: { type: 'color_classification', enabled: true, name: 'Classification couleur', colorSpace: 'hsv', classLabels: ['Rouge', 'Vert', 'Bleu'] } },
  { type: 'color_uniformity', category: 'color', name: 'Uniformité', description: 'Évalue l\'uniformité de couleur', icon: 'Blend', defaultParams: { type: 'color_uniformity', enabled: true, name: 'Uniformité couleur', colorSpace: 'lab', uniformityThreshold: 10 } },
  { type: 'color_difference', category: 'color', name: 'Différence (Delta E)', description: 'Calcule la différence de couleur', icon: 'Contrast', defaultParams: { type: 'color_difference', enabled: true, name: 'Delta E', colorSpace: 'lab', deltaEThreshold: 3 } },

  // === DÉTECTION DE FORMES ===
  { type: 'shape_circle', category: 'shape', name: 'Cercle', description: 'Détecte des cercles (Hough)', icon: 'Circle', defaultParams: { type: 'shape_circle', enabled: true, name: 'Détection cercle', detectionMethod: 'hough', minSize: 10, maxSize: 500 } },
  { type: 'shape_rectangle', category: 'shape', name: 'Rectangle', description: 'Détecte des rectangles', icon: 'RectangleHorizontal', defaultParams: { type: 'shape_rectangle', enabled: true, name: 'Détection rectangle', detectionMethod: 'contour', minSize: 20, maxSize: 1000, aspectRatioRange: { min: 0.5, max: 2.0 } } },
  { type: 'shape_polygon', category: 'shape', name: 'Polygone', description: 'Détecte des polygones réguliers', icon: 'Hexagon', defaultParams: { type: 'shape_polygon', enabled: true, name: 'Détection polygone', detectionMethod: 'contour', minSize: 20, maxSize: 500, polygonSides: 6 } },
  { type: 'shape_ellipse', category: 'shape', name: 'Ellipse', description: 'Détecte des ellipses', icon: 'Ellipsis', defaultParams: { type: 'shape_ellipse', enabled: true, name: 'Détection ellipse', detectionMethod: 'contour', minSize: 20, maxSize: 500 } },
  { type: 'shape_line', category: 'shape', name: 'Ligne', description: 'Détecte des lignes (Hough)', icon: 'Minus', defaultParams: { type: 'shape_line', enabled: true, name: 'Détection ligne', detectionMethod: 'hough', minSize: 30, maxSize: 2000 } },
  { type: 'shape_arbitrary', category: 'shape', name: 'Forme arbitraire', description: 'Détecte une forme personnalisée', icon: 'Sparkles', defaultParams: { type: 'shape_arbitrary', enabled: true, name: 'Forme personnalisée', detectionMethod: 'contour', minSize: 20, maxSize: 1000 } },

  // === DÉTECTION DE DÉFAUTS ===
  { type: 'defect_scratch', category: 'defect', name: 'Rayures', description: 'Détecte les rayures sur surface', icon: 'Slash', defaultParams: { type: 'defect_scratch', enabled: true, name: 'Détection rayures', sensitivity: 70, minDefectSize: 10 } },
  { type: 'defect_crack', category: 'defect', name: 'Fissures', description: 'Détecte les fissures et craquelures', icon: 'Zap', defaultParams: { type: 'defect_crack', enabled: true, name: 'Détection fissures', sensitivity: 80, minDefectSize: 5 } },
  { type: 'defect_stain', category: 'defect', name: 'Taches', description: 'Détecte les taches et salissures', icon: 'Droplet', defaultParams: { type: 'defect_stain', enabled: true, name: 'Détection taches', sensitivity: 60, minDefectSize: 20 } },
  { type: 'defect_bubble', category: 'defect', name: 'Bulles', description: 'Détecte les bulles d\'air', icon: 'CircleDot', defaultParams: { type: 'defect_bubble', enabled: true, name: 'Détection bulles', sensitivity: 65, minDefectSize: 5 } },
  { type: 'defect_dent', category: 'defect', name: 'Bosses/Creux', description: 'Détecte les déformations', icon: 'Waves', defaultParams: { type: 'defect_dent', enabled: true, name: 'Détection déformations', sensitivity: 75, minDefectSize: 15 } },
  { type: 'defect_contamination', category: 'defect', name: 'Contamination', description: 'Détecte les contaminations', icon: 'Bug', defaultParams: { type: 'defect_contamination', enabled: true, name: 'Détection contamination', sensitivity: 85, minDefectSize: 3 } },
  { type: 'defect_surface', category: 'defect', name: 'Défaut surface', description: 'Détection générale de défauts de surface', icon: 'ScanLine', defaultParams: { type: 'defect_surface', enabled: true, name: 'Défaut surface', sensitivity: 70, minDefectSize: 10 } },
  { type: 'defect_golden_sample', category: 'defect', name: 'Golden Sample', description: 'Comparaison à un échantillon de référence', icon: 'Star', defaultParams: { type: 'defect_golden_sample', enabled: true, name: 'Comparaison référence', sensitivity: 80, minDefectSize: 5 } },
  { type: 'defect_texture', category: 'defect', name: 'Texture', description: 'Analyse de défauts par texture', icon: 'Grip', defaultParams: { type: 'defect_texture', enabled: true, name: 'Analyse texture', sensitivity: 75, minDefectSize: 10, textureFeatures: ['contrast', 'homogeneity'] } },

  // === IDENTIFICATION ===
  { type: 'id_logo', category: 'identification', name: 'Logo', description: 'Reconnaissance de logo', icon: 'Aperture', defaultParams: { type: 'id_logo', enabled: true, name: 'Reconnaissance logo', referenceImages: [], minMatchScore: 0.75, allowRotation: true, allowScale: true } },
  { type: 'id_emblem', category: 'identification', name: 'Blason', description: 'Reconnaissance de blason / emblème', icon: 'Shield', defaultParams: { type: 'id_emblem', enabled: true, name: 'Reconnaissance blason', referenceImages: [], minMatchScore: 0.7, allowRotation: true, allowScale: true } },
  { type: 'id_label', category: 'identification', name: 'Étiquette', description: 'Reconnaissance et validation d\'étiquette complète', icon: 'Tag', defaultParams: { type: 'id_label', enabled: true, name: 'Reconnaissance étiquette', referenceImages: [], minMatchScore: 0.8, allowRotation: false, allowScale: false } },
  { type: 'id_brand', category: 'identification', name: 'Marque', description: 'Identification de marque', icon: 'BadgeCheck', defaultParams: { type: 'id_brand', enabled: true, name: 'Identification marque', referenceImages: [], minMatchScore: 0.75, allowRotation: true, allowScale: true } },
  { type: 'id_model', category: 'identification', name: 'Modèle', description: 'Identification de modèle produit', icon: 'Package', defaultParams: { type: 'id_model', enabled: true, name: 'Identification modèle', referenceImages: [], minMatchScore: 0.8, allowRotation: false, allowScale: false } },
  { type: 'id_product', category: 'identification', name: 'Produit', description: 'Identification complète du produit', icon: 'Box', defaultParams: { type: 'id_product', enabled: true, name: 'Identification produit', referenceImages: [], minMatchScore: 0.85, allowRotation: false, allowScale: false } },
  { type: 'id_packaging', category: 'identification', name: 'Emballage', description: 'Vérification de l\'emballage', icon: 'Package2', defaultParams: { type: 'id_packaging', enabled: true, name: 'Vérification emballage', referenceImages: [], minMatchScore: 0.75, allowRotation: false, allowScale: false } },

  // === CALIBRATION ===
  { type: 'calib_pixel_to_mm', category: 'calibration', name: 'Pixel → mm', description: 'Calibration pixel vers millimètres', icon: 'Ruler', defaultParams: { type: 'calib_pixel_to_mm', enabled: true, name: 'Calibration px→mm', pixelToMmRatio: 0.1 } },
  { type: 'calib_perspective', category: 'calibration', name: 'Perspective', description: 'Correction de perspective', icon: 'Move3d', defaultParams: { type: 'calib_perspective', enabled: true, name: 'Correction perspective' } },
  { type: 'calib_lens_distortion', category: 'calibration', name: 'Distorsion', description: 'Correction de distorsion optique', icon: 'Aperture', defaultParams: { type: 'calib_lens_distortion', enabled: true, name: 'Correction distorsion' } },
  { type: 'calib_checkerboard', category: 'calibration', name: 'Damier', description: 'Calibration par mire damier', icon: 'Grid3x3', defaultParams: { type: 'calib_checkerboard', enabled: true, name: 'Calibration damier', checkerboardSize: { rows: 9, cols: 6, squareSize: 25 } } },
];

// Catégories avec métadonnées
export const ALGORITHM_CATEGORIES: Record<AlgorithmCategory, { name: string; icon: string; description: string }> = {
  measurement: { name: 'Mesures', icon: 'Ruler', description: 'Mesures dimensionnelles précises' },
  presence: { name: 'Présence/Absence', icon: 'Eye', description: 'Détection de présence ou absence d\'éléments' },
  pattern: { name: 'Pattern Matching', icon: 'Shapes', description: 'Correspondance de modèles et formes' },
  ocr: { name: 'OCR / OCV', icon: 'Type', description: 'Reconnaissance et vérification de caractères' },
  barcode: { name: 'Codes-barres', icon: 'QrCode', description: 'Lecture de codes 1D et 2D' },
  blob: { name: 'Analyse Blob', icon: 'Boxes', description: 'Détection et analyse de régions' },
  edge: { name: 'Contours', icon: 'SquareDashed', description: 'Détection et analyse de contours' },
  color: { name: 'Couleur', icon: 'Palette', description: 'Analyse colorimétrique' },
  shape: { name: 'Formes', icon: 'Hexagon', description: 'Détection de formes géométriques' },
  defect: { name: 'Défauts', icon: 'AlertTriangle', description: 'Détection de défauts de surface' },
  identification: { name: 'Identification', icon: 'Fingerprint', description: 'Identification de logos, marques, produits' },
  calibration: { name: 'Calibration', icon: 'Settings', description: 'Outils de calibration et transformation' },
};