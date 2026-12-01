package adco.helixsongview.interfaces;

import android.view.View;
import adco.helixsongview.setmenu.SetListItemViewHolder;

public interface SetItemTouchInterface {
    void onItemMoved(int fromPosition, int toPosition);
    void onItemClicked(MainActivityInterface mainActivityInterface, int position);
    void onRowSelected(SetListItemViewHolder myViewHolder);
    default void onSongLongPress(int position, View view) {}
}
