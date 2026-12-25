package com.jackaroo.screencatch

import com.jackaroo.screencatch.domain.DeckTrackerImpl
import com.jackaroo.screencatch.model.IDeckTracker
import com.jackaroo.screencatch.model.IScreenAnalyzer
import com.jackaroo.screencatch.vision.ScreenAnalyzerImpl

object AppGraph {
    val tracker: IDeckTracker = DeckTrackerImpl()
    val analyzer: IScreenAnalyzer = ScreenAnalyzerImpl(tracker)
}
