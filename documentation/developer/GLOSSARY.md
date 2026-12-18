# cluster3d-core developer glossary

One name per concept in new code, comments and docs. The project-wide rules are in
`agents/extension-team/shared/NAMING_AND_CONCEPTS.md` (QPSC monorepo); this file adds the terms
specific to this library and lists the names that must not change. Everything below was read
from the code; when the code changes, change this file in the same commit.

This is a library, not a QuPath extension. Two frontends depend on it and shade it into their
own jars: `qupath-extension-cluster-3d-navigator` and QP-CAT's "3D View" tab. A change here
reaches users only through a release of each frontend.

## Terms

| Concept | Use | Where |
|---|---|---|
| Point cloud | one point per detection, with the raw measurement values kept beside the plotted ones | `model/PointCloudData` |
| Cell ref | the index-aligned link from a plotted point back to its cell: which image, where | `model/CellRef` |
| Axis | one of the measurements plotted on x, y, z; the choice is remembered per project | `io/AxisChoice`, `ui/AxisPickerDialog` |
| Embedding tuple | a complete set of axes found by name (`UMAP`, `PCA`, `PC`, `tSNE` families) | `io/AxisAutoDetect` |
| Host | the frontend that owns the pane; it hands over the images to read | `Cluster3DNavigatorPane.initializeForHost` |
| Pick | finding the point under the mouse through a screen-space bucket grid | `render/PickGrid` |
| Crop | a small image region centered on a cell, sized as a multiple of the cell's bounding box | `service/CellCropService` |
| Navigate | open the cell's image if needed, center the viewer on the cell and select it | `service/ViewerNavigator` |
| Representatives | the cells shown per cluster as example crops | preference `representativesPerCluster` |
| Figure legend | the plot beside a full legend, for saving as a figure | `ui/FigureLegend` |

## Never change

Contracts with the two frontends and with saved preferences. Add to them; do not rename or
remove without changing both frontends in step.

- **Maven coordinates** `io.github.uw-loci:cluster3d-core` and the package root
  `qupath.ext.cluster3d`.
- **Classes the frontends import**: `ui.Cluster3DNavigatorPane`, `ui.FigureLegend`,
  `prefs.Cluster3DNavPreferences`. On the pane: the constructor
  `Cluster3DNavigatorPane(QuPathGUI)`, `titleProperty()`, `initialLoad()`, the three
  `initializeForHost(...)` forms, `setPreviewChannels(...)`, `exportView(double)`, `reload()`,
  `dispose()`.
- **Preference keys** in `prefs/Cluster3DNavPreferences` with the prefix `cluster3dnav.`:
  `windowX`, `windowY`, `windowW`, `windowH`, `mode`, `dimensions`, `cropScale`, `pointSize`,
  `depthCue`, `showTripod`, `hoverPreview`, `showCellImages`, `showDetectionOutlines`,
  `representativesPerCluster`, `cellLimitPerImage`, `subsampleSeed`, `backgroundColor`. The
  stored values of `dimensions` are `2d` and `3d`. Both
  frontends share these keys, so a setting made in one shows in the other.
- **Per-project axis keys** `cluster3dnav.axis.<hash>.x`, `.y`, `.z` (`axisKey`): the hash of
  the project key keeps the key under Java's 80-character limit. Changing the hash forgets
  every remembered axis choice.
- **Measurement-name matching** in `AxisAutoDetect`: which names count as `UMAP`, `PCA`, `PC`
  or `tSNE` axes. Users' saved measurements are matched by these patterns; loosening or
  tightening them changes which axes open by default.

- **The pane's title text** `Cluster 3D Navigator` and `Cluster 3D Navigator - <image>`
  (`titleProperty()`): the standalone window binds its title to it, and saved window positions
  are keyed on the title.

Nothing is written to an image or a project; the library reads detections and their
measurements.
