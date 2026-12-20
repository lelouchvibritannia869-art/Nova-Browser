package com.nova.browser

/** The exact JavaScript game engine embedded in the offline start page and executed by JVM tests. */
internal object Nova2048Engine {
    const val SCRIPT = """
(function(root) {
  function create(initialBoard, randomSource) {
    var cells = initialBoard && initialBoard.length === 16 ? initialBoard.slice(0) : [0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0];
    var score = 0;
    var random = typeof randomSource === 'function' ? randomSource : Math.random;
    function snapshot() { return cells.slice(0); }
    function canMove() {
      var row, col, index;
      for (index = 0; index < 16; index++) if (cells[index] === 0) return true;
      for (row = 0; row < 4; row++) for (col = 0; col < 4; col++) {
        index = row * 4 + col;
        if (col < 3 && cells[index] === cells[index + 1]) return true;
        if (row < 3 && cells[index] === cells[index + 4]) return true;
      }
      return false;
    }
    function spawnTile() {
      var empty = [], index, value;
      for (index = 0; index < 16; index++) if (cells[index] === 0) empty.push(index);
      if (!empty.length) return false;
      index = empty[Math.min(empty.length - 1, Math.floor(Math.max(0, random()) * empty.length))];
      value = random() < 0.9 ? 2 : 4;
      cells[index] = value;
      return true;
    }
    function move(direction) {
      if (['left','right','up','down'].indexOf(direction) < 0) throw new Error('Invalid move direction');
      var next = cells.slice(0), gained = 0, changed = false, line, offset, row, col, indexes, values, merged, i, value;
      for (line = 0; line < 4; line++) {
        indexes = [];
        for (offset = 0; offset < 4; offset++) {
          row = direction === 'up' ? offset : direction === 'down' ? 3 - offset : line;
          col = direction === 'left' ? offset : direction === 'right' ? 3 - offset : line;
          indexes.push(row * 4 + col);
        }
        values = [];
        for (i = 0; i < 4; i++) if (cells[indexes[i]] !== 0) values.push(cells[indexes[i]]);
        merged = [];
        for (i = 0; i < values.length; i++) {
          if (i + 1 < values.length && values[i] === values[i + 1]) {
            value = values[i] * 2;
            merged.push(value);
            gained += value;
            i++;
          } else merged.push(values[i]);
        }
        while (merged.length < 4) merged.push(0);
        for (i = 0; i < 4; i++) {
          if (next[indexes[i]] !== merged[i]) changed = true;
          next[indexes[i]] = merged[i];
        }
      }
      if (!changed) return { changed: false, score: score, gained: 0, board: snapshot(), gameOver: !canMove() };
      cells = next;
      score += gained;
      spawnTile();
      return { changed: true, score: score, gained: gained, board: snapshot(), gameOver: !canMove() };
    }
    function reset() {
      cells = [0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0];
      score = 0;
      spawnTile(); spawnTile();
      return { board: snapshot(), score: score };
    }
    return { move: move, reset: reset, board: snapshot, score: function() { return score; }, canMove: canMove, isGameOver: function() { return !canMove(); } };
  }
  root.Nova2048Engine = { create: create };
})(this);
"""
}
