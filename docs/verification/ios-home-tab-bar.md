# iOS home tab bar

Use a simulator with the bundled offline fleet. The check needs no computer.

Run `HomeTabBarUITests`. Then check by hand, on iOS 26 or later and on iOS 16 or 17:

1. Rows scroll under the bar. The last row scrolls clear of it.
2. Tap each tab. The selection slides to it.
3. Drag along the bar. The selection follows the finger and grows. The icon under it grows.
4. Release on a tab. That tab opens.
5. Tap the search button. Search opens. Swipe back.
6. Turn on Reduce Motion. The selection changes with no spring.
7. Turn on Reduce Transparency. The labels stay readable.
8. Turn on VoiceOver. Each tab reads its name and "selected" for the open one.
9. Set the largest text size. No label is cut.
10. Open the app on an iPad and on a Mac. The bar stays centred and no wider than 440 points.
