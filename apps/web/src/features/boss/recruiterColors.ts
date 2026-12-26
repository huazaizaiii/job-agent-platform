import type { Capture } from "./model";

// Alternate dark and light fills. Each fill has a contrasting text color.
const palette = [
  "#224bdd",
  "#ffbd32",
  "#00734a",
  "#f397de",
  "#330d42",
  "#27cbe6",
  "#c8124d",
  "#74e15b",
];

export function recruiterColors(jobs: Capture[]) {
  // Offsets 1, 2 and 3 cover the list and all responsive grid widths.
  // Consider every occurrence, including groups split by a time sort.
  const groups = jobs.map((job) => job.hrGroupNumber);
  const neighbors = new Map<number, Map<number, number>>();
  groups.forEach((group, i) => {
    if (!group) return;
    const near = neighbors.get(group) ?? new Map<number, number>();
    for (let d = 1; d <= 3; d++) {
      for (const other of [groups[i - d], groups[i + d]]) {
        if (!other || other === group) continue;
        near.set(other, (near.get(other) ?? 0) + (d === 1 ? 4 : 1));
      }
    }
    neighbors.set(group, near);
  });

  const assigned = new Map<number, number>();
  // Assign the most constrained groups first when the sort splits up an HR.
  for (const [group, near] of [...neighbors].sort(
    (a, b) => b[1].size - a[1].size,
  )) {
    const candidates = palette.map((_, offset) => {
      const index = (group - 1 + offset) % palette.length;
      let repeats = 0;
      let sameTone = 0;
      for (const [other, weight] of near) {
        const color = assigned.get(other);
        if (color === undefined) continue;
        if (index === color) repeats += weight;
        if (index % 2 === color % 2) sameTone += weight;
      }
      return { index, repeats, sameTone };
    });
    // Avoid repeating a color first, then favor alternating dark/light fills.
    candidates.sort((a, b) => a.repeats - b.repeats || a.sameTone - b.sameTone);
    assigned.set(group, candidates[0].index);
  }
  return (group: number) => {
    const index = assigned.get(group) ?? (group - 1) % palette.length;
    return {
      "--hr-accent": palette[index],
      "--hr-ink": index % 2 ? "#101828" : "#fff",
    };
  };
}
